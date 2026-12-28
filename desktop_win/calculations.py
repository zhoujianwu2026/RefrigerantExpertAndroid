from dataclasses import dataclass, field
from enum import Enum
import math
from typing import List, Optional, Tuple

from engine import (
    FLUID_MAP,
    FluidState,
    LAST_ERROR,
    RefrigerantSpec,
    eval_pq,
    eval_pt,
    eval_qt,
    resolve_hp,
    resolve_ps,
)


class CycleConfigType(Enum):
    SINGLE_STAGE = "单级压缩制冷"
    SINGLE_WITH_IHX = "带回热器单级"
    CASCADE = "双级复叠循环"
    HEAT_PUMP = "单级热泵循环"


class LockMode(Enum):
    CAPACITY = "给定冷量/热量"
    DISPLACEMENT = "给定理论/低温排量"
    HIGH_DISPLACEMENT = "给定高温排量"


class TempBasis(Enum):
    MEAN = "平均温度"
    DEW = "露点温度"
    BUBBLE = "泡点温度"


@dataclass
class CycleInput:
    config_type: CycleConfigType = CycleConfigType.SINGLE_STAGE
    evap_tc: float = -5.0
    cond_tc: float = 40.0
    superheat_k: float = 8.0
    subcooling_k: float = 5.0
    eta_is: float = 0.72
    eta_vol: float = 0.82
    suction_dp_bar: float = 0.0
    discharge_dp_bar: float = 0.0
    ihx_eff: float = 0.65
    temp_basis: TempBasis = TempBasis.MEAN
    lock_mode: LockMode = LockMode.CAPACITY
    capacity_kw: float = 15.0
    displacement_m3h: float = 25.0
    cascade_high_fluid_id: str = "R-134a"
    cascade_mid_tc: float = -10.0
    cascade_hx_approach_k: float = 5.0
    high_displacement_m3h: float = 18.0


@dataclass
class CycleStatePoint:
    code: str
    name: str
    state: FluidState


@dataclass
class CycleResult:
    config_type: CycleConfigType
    fluid: RefrigerantSpec
    high_fluid: Optional[RefrigerantSpec] = None
    evap_p_bar: float = float("nan")
    cond_p_bar: float = float("nan")
    pressure_ratio: float = float("nan")
    discharge_tc: float = float("nan")
    evap_cap_kw: float = float("nan")
    cond_cap_kw: float = float("nan")
    comp_work_kw: float = float("nan")
    cop_cooling: float = float("nan")
    cop_heating: float = float("nan")
    mass_flow_kgs: float = float("nan")
    theoretical_disp_m3h: float = float("nan")
    glide_evap_k: float = 0.0
    glide_cond_k: float = 0.0
    states: List[CycleStatePoint] = field(default_factory=list)
    dome_liq: List[Tuple[float, float]] = field(default_factory=list)
    dome_vap: List[Tuple[float, float]] = field(default_factory=list)
    loop_pts: List[Tuple[float, float]] = field(default_factory=list)
    expansion_quality: float = float("nan")
    low_cond_cap_kw: Optional[float] = None
    high_evap_cap_kw: Optional[float] = None
    high_comp_work_kw: Optional[float] = None
    low_comp_work_kw: Optional[float] = None
    high_pressure_ratio: Optional[float] = None
    high_discharge_tc: Optional[float] = None
    high_mass_flow_kgs: Optional[float] = None
    high_theoretical_disp_m3h: Optional[float] = None
    high_expansion_quality: Optional[float] = None
    high_dome_liq: List[Tuple[float, float]] = field(default_factory=list)
    high_dome_vap: List[Tuple[float, float]] = field(default_factory=list)
    high_loop_pts: List[Tuple[float, float]] = field(default_factory=list)
    error_message: Optional[str] = None


def _resolve_sat_p(fluid: RefrigerantSpec, tc: float, basis: TempBasis) -> Optional[float]:
    if basis == TempBasis.DEW:
        st = eval_qt(fluid, 1.0, tc)
        raw = st.p_bar if st else None
    elif basis == TempBasis.BUBBLE:
        st = eval_qt(fluid, 0.0, tc)
        raw = st.p_bar if st else None
    else:
        if not fluid.is_blend_with_glide:
            st = eval_qt(fluid, 1.0, tc)
            raw = st.p_bar if st else None
        else:
            s_dew = eval_qt(fluid, 1.0, tc)
            s_bub = eval_qt(fluid, 0.0, tc)
            if s_dew and s_bub:
                p = 0.5 * (s_dew.p_bar + s_bub.p_bar)
                for _ in range(4):
                    t0 = eval_pq(fluid, p, 0.0)
                    t1 = eval_pq(fluid, p, 1.0)
                    if not t0 or not t1:
                        break
                    err = tc - 0.5 * (t0.t_c + t1.t_c)
                    pn = eval_qt(fluid, 0.5, tc + err)
                    if pn and math.isfinite(pn.p_bar):
                        p = pn.p_bar
                raw = p
            else:
                raw = s_dew.p_bar if s_dew else (s_bub.p_bar if s_bub else None)
    if raw is None:
        st = eval_qt(fluid, 0.5, tc)
        return st.p_bar if st else None
    return raw


def _build_dome(fluid: RefrigerantSpec, t_low_hint: float):
    t_crit = fluid.t_crit_c - 0.5
    t_min = max(fluid.nbp_c - 15.0, min(-45.0, t_low_hint - 15.0))
    liq, vap = [], []
    for i in range(36):
        t = t_min + (t_crit - t_min) * (i / 35.0)
        l = eval_qt(fluid, 0.0, t)
        v = eval_qt(fluid, 1.0, t)
        if l and v and math.isfinite(l.p_bar) and math.isfinite(v.p_bar):
            liq.append((l.h_kj_kg, l.p_bar))
            vap.append((v.h_kj_kg, v.p_bar))
    return liq, vap


def _solve_single(
    fluid: RefrigerantSpec, evap_tc: float, cond_tc: float, sh: float, sc: float,
    eta_is: float, eta_vol: float, suc_dp: float, dis_dp: float,
    use_ihx: bool, ihx_eff: float, basis: TempBasis,
    lock_mode: LockMode, cap_kw: float, disp_m3h: float, is_hp: bool
) -> Tuple[Optional[CycleResult], Optional[str]]:
    pe = _resolve_sat_p(fluid, evap_tc, basis)
    if pe is None:
        return None, f"无法计算 {fluid.display_name} 在蒸发温度 {evap_tc}°C 的饱和压力"
    pc = _resolve_sat_p(fluid, cond_tc, basis)
    if pc is None:
        return None, f"无法计算 {fluid.display_name} 在冷凝温度 {cond_tc}°C 的饱和压力"
    if pc <= pe:
        return None, "冷凝压力必须高于蒸发压力"

    eb = eval_pq(fluid, pe, 0.0)
    ed = eval_pq(fluid, pe, 1.0)
    cb = eval_pq(fluid, pc, 0.0)
    cd = eval_pq(fluid, pc, 1.0)
    if not (eb and ed and cb and cd):
        return None, "饱和点计算失败"

    p_suc = max(0.08, pe - suc_dp)
    p_dis = pc + dis_dp

    s1_evap = eval_pt(fluid, p_suc, ed.t_c + max(0.0, sh)) if (sh > 0.05 or suc_dp > 0.001) else ed
    s1_evap = s1_evap or ed
    s3_cond = eval_pt(fluid, pc, cb.t_c - max(0.0, sc)) if sc > 0.05 else cb
    s3_cond = s3_cond or cb

    s1_comp, s3_exp = s1_evap, s3_cond
    if use_ihx and s3_cond.t_c > s1_evap.t_c + 0.5:
        eff = max(0.0, min(0.95, ihx_eff))
        s1_max = eval_pt(fluid, p_suc, s3_cond.t_c)
        dh_max = max(0.0, s1_max.h_kj_kg - s1_evap.h_kj_kg) if s1_max else 0.0
        dh = eff * dh_max
        if dh > 0.1:
            s1_comp = resolve_hp(fluid, s1_evap.h_kj_kg + dh, p_suc) or s1_evap
            s3_exp = resolve_hp(fluid, s3_cond.h_kj_kg - dh, pc) or s3_cond

    s2_is = resolve_ps(fluid, p_dis, s1_comp.s_kj_kg_k)
    if s2_is is None:
        return None, f"等熵压缩计算失败 ({LAST_ERROR[:80]})"

    e_is = max(0.35, min(0.99, eta_is))
    h2_act = s1_comp.h_kj_kg + (s2_is.h_kj_kg - s1_comp.h_kj_kg) / e_is
    s2 = resolve_hp(fluid, h2_act, p_dis)
    if s2 is None:
        return None, f"实际排气状态计算失败 ({LAST_ERROR[:80]})"

    s4 = resolve_hp(fluid, s3_exp.h_kj_kg, pe)
    if s4 is None:
        return None, f"节流出口状态计算失败 ({LAST_ERROR[:80]})"
    if not math.isfinite(s4.quality):
        q4 = max(0.0, min(1.0, (s4.h_kj_kg - eb.h_kj_kg) / max(1e-6, ed.h_kj_kg - eb.h_kj_kg)))
        s4.quality = q4

    qe_u = s1_evap.h_kj_kg - s4.h_kj_kg
    qc_u = s2.h_kj_kg - s3_cond.h_kj_kg
    w_u = s2.h_kj_kg - s1_comp.h_kj_kg
    if qe_u <= 0.1 or w_u <= 0.1:
        return None, "当前工况下循环无有效制冷/做功，请调整温度"

    e_vol = max(0.35, min(1.0, eta_vol))
    if lock_mode == LockMode.CAPACITY:
        denom = qc_u if is_hp else qe_u
        m_flow = max(1e-4, cap_kw) / denom
        disp = (m_flow / s1_comp.rho_kg_m3) * 3600.0 / e_vol
    else:
        disp = max(0.1, disp_m3h)
        m_flow = (disp * e_vol / 3600.0) * s1_comp.rho_kg_m3

    states = (
        [
            CycleStatePoint("1'", "蒸发器出口", s1_evap),
            CycleStatePoint("1", "压缩机吸气", s1_comp),
            CycleStatePoint("2", "压缩机排气", s2),
            CycleStatePoint("3", "冷凝器出口", s3_cond),
            CycleStatePoint("3'", "回热液出口", s3_exp),
            CycleStatePoint("4", "膨胀阀出口", s4),
        ]
        if use_ihx
        else [
            CycleStatePoint("1", "压缩机吸气", s1_comp),
            CycleStatePoint("2", "压缩机排气", s2),
            CycleStatePoint("3", "冷凝器出口", s3_cond),
            CycleStatePoint("4", "膨胀阀出口", s4),
        ]
    )
    dl, dv = _build_dome(fluid, evap_tc)
    loop = [(pt.state.h_kj_kg, pt.state.p_bar) for pt in states]
    cfg = CycleConfigType.HEAT_PUMP if is_hp else (CycleConfigType.SINGLE_WITH_IHX if use_ihx else CycleConfigType.SINGLE_STAGE)
    return CycleResult(
        config_type=cfg,
        fluid=fluid,
        evap_p_bar=pe,
        cond_p_bar=pc,
        pressure_ratio=p_dis / p_suc,
        discharge_tc=s2.t_c,
        evap_cap_kw=m_flow * qe_u,
        cond_cap_kw=m_flow * qc_u,
        comp_work_kw=m_flow * w_u,
        cop_cooling=qe_u / w_u,
        cop_heating=qc_u / w_u,
        mass_flow_kgs=m_flow,
        theoretical_disp_m3h=disp,
        glide_evap_k=ed.t_c - eb.t_c,
        glide_cond_k=cd.t_c - cb.t_c,
        states=states,
        dome_liq=dl,
        dome_vap=dv,
        loop_pts=loop,
        expansion_quality=s4.quality,
    ), None


def calculate_cycle(fluid: RefrigerantSpec, inp: CycleInput) -> CycleResult:
    if inp.config_type != CycleConfigType.CASCADE:
        res, err = _solve_single(
            fluid, inp.evap_tc, inp.cond_tc, inp.superheat_k, inp.subcooling_k,
            inp.eta_is, inp.eta_vol, inp.suction_dp_bar, inp.discharge_dp_bar,
            inp.config_type == CycleConfigType.SINGLE_WITH_IHX, inp.ihx_eff,
            inp.temp_basis, inp.lock_mode, inp.capacity_kw, inp.displacement_m3h,
            inp.config_type == CycleConfigType.HEAT_PUMP,
        )
        return res or CycleResult(config_type=inp.config_type, fluid=fluid, error_message=err or "计算失败")

    high_fluid = FLUID_MAP[inp.cascade_high_fluid_id]
    high_evap_tc = inp.cascade_mid_tc - inp.cascade_hx_approach_k
    if inp.lock_mode == LockMode.HIGH_DISPLACEMENT:
        h_res, h_err = _solve_single(
            high_fluid, high_evap_tc, inp.cond_tc, inp.superheat_k, inp.subcooling_k,
            inp.eta_is, inp.eta_vol, 0.0, 0.0, False, 0.0, inp.temp_basis,
            LockMode.DISPLACEMENT, 0.0, inp.high_displacement_m3h, False
        )
        if not h_res:
            return CycleResult(config_type=CycleConfigType.CASCADE, fluid=fluid, error_message=f"高温级({high_fluid.display_name}): {h_err}")
        l_res, l_err = _solve_single(
            fluid, inp.evap_tc, inp.cascade_mid_tc, inp.superheat_k, inp.subcooling_k,
            inp.eta_is, inp.eta_vol, inp.suction_dp_bar, inp.discharge_dp_bar, False, 0.0, inp.temp_basis,
            LockMode.CAPACITY, h_res.evap_cap_kw, 0.0, True
        )
        if not l_res:
            return CycleResult(config_type=CycleConfigType.CASCADE, fluid=fluid, error_message=f"低温级: {l_err}")
    else:
        l_res, l_err = _solve_single(
            fluid, inp.evap_tc, inp.cascade_mid_tc, inp.superheat_k, inp.subcooling_k,
            inp.eta_is, inp.eta_vol, inp.suction_dp_bar, inp.discharge_dp_bar, False, 0.0, inp.temp_basis,
            inp.lock_mode, inp.capacity_kw, inp.displacement_m3h, False
        )
        if not l_res:
            return CycleResult(config_type=CycleConfigType.CASCADE, fluid=fluid, error_message=f"低温级: {l_err}")
        h_res, h_err = _solve_single(
            high_fluid, high_evap_tc, inp.cond_tc, inp.superheat_k, inp.subcooling_k,
            inp.eta_is, inp.eta_vol, 0.0, 0.0, False, 0.0, inp.temp_basis,
            LockMode.CAPACITY, l_res.cond_cap_kw, 0.0, False
        )
        if not h_res:
            return CycleResult(config_type=CycleConfigType.CASCADE, fluid=fluid, error_message=f"高温级({high_fluid.display_name}): {h_err}")

    tot_w = l_res.comp_work_kw + h_res.comp_work_kw
    merged = (
        [CycleStatePoint(f"L{s.code}", f"低温 {s.name}", s.state) for s in l_res.states]
        + [CycleStatePoint(f"H{s.code}", f"高温 {s.name}", s.state) for s in h_res.states]
    )
    low_cond_cap = l_res.cond_cap_kw
    l_res.config_type = CycleConfigType.CASCADE
    l_res.high_fluid = high_fluid
    l_res.low_cond_cap_kw = low_cond_cap
    l_res.high_evap_cap_kw = h_res.evap_cap_kw
    l_res.cond_cap_kw = h_res.cond_cap_kw
    l_res.comp_work_kw = tot_w
    l_res.cop_cooling = l_res.evap_cap_kw / tot_w
    l_res.cop_heating = h_res.cond_cap_kw / tot_w
    l_res.states = merged
    l_res.high_comp_work_kw = h_res.comp_work_kw
    l_res.low_comp_work_kw = l_res.comp_work_kw - h_res.comp_work_kw
    l_res.high_pressure_ratio = h_res.pressure_ratio
    l_res.high_discharge_tc = h_res.discharge_tc
    l_res.high_mass_flow_kgs = h_res.mass_flow_kgs
    l_res.high_theoretical_disp_m3h = h_res.theoretical_disp_m3h
    l_res.high_expansion_quality = h_res.expansion_quality
    l_res.high_dome_liq = h_res.dome_liq
    l_res.high_dome_vap = h_res.dome_vap
    l_res.high_loop_pts = h_res.loop_pts
    return l_res


# ---------- LINE SIZING ----------
COPPER_PIPES = [
    ("1/4\"", 6.35, 4.83), ("3/8\"", 9.53, 7.90), ("1/2\"", 12.70, 10.92),
    ("5/8\"", 15.88, 13.84), ("3/4\"", 19.05, 16.92), ("7/8\"", 22.23, 19.94),
    ("1-1/8\"", 28.58, 26.04), ("1-3/8\"", 34.93, 32.13), ("1-5/8\"", 41.28, 38.23),
    ("2-1/8\"", 53.98, 50.42), ("2-5/8\"", 66.68, 62.61), ("3-1/8\"", 79.38, 74.80),
    ("3-5/8\"", 92.08, 86.99), ("4-1/8\"", 104.78, 99.18),
]


class LineType(Enum):
    SUCTION = ("吸气管", 3.5, 15.0, 8.0, 1.5)
    DISCHARGE = ("排气管", 4.0, 18.0, 11.0, 1.0)
    LIQUID = ("液管", 0.3, 1.5, 0.9, 0.8)

    def __init__(self, label, vmin, vmax, target, max_dt):
        self.label = label
        self.vmin = vmin
        self.vmax = vmax
        self.target = target
        self.max_dt = max_dt


def calculate_line_sizing(
    fluid: RefrigerantSpec, line_type: LineType, evap_tc: float, cond_tc: float,
    sh: float, sc: float, cap_kw: float, eq_len_m: float, max_dt_k: float, riser: bool
):
    pe_st = eval_qt(fluid, 1.0, evap_tc)
    pc_st = eval_qt(fluid, 1.0, cond_tc)
    if not (pe_st and pc_st):
        return None, "无法计算饱和压力"
    pe, pc = pe_st.p_bar, pc_st.p_bar
    s1_dew = eval_pq(fluid, pe, 1.0)
    s3_bub = eval_pq(fluid, pc, 0.0)
    if not (s1_dew and s3_bub):
        return None, "饱和状态失败"
    s1 = eval_pt(fluid, pe, s1_dew.t_c + sh) if sh > 0.05 else s1_dew
    s3 = eval_pt(fluid, pc, s3_bub.t_c - sc) if sc > 0.05 else s3_bub
    s1, s3 = s1 or s1_dew, s3 or s3_bub
    q_u = s1.h_kj_kg - s3.h_kj_kg
    if q_u <= 0.1:
        return None, "单位制冷量无效"
    m_flow = max(1e-4, cap_kw) / q_u

    if line_type == LineType.SUCTION:
        lst, ref_p = s1, pe
    elif line_type == LineType.DISCHARGE:
        s2is = resolve_ps(fluid, pc, s1.s_kj_kg_k)
        h2 = s1.h_kj_kg + (s2is.h_kj_kg - s1.h_kj_kg) / 0.72 if s2is else s1.h_kj_kg + 40.0
        lst = resolve_hp(fluid, h2, pc) or s1
        ref_p = pc
    else:
        lst, ref_p = s3, pc

    rho = lst.rho_kg_m3
    mu = max(1e-7, lst.mu_upas * 1e-6)
    t_ref_st = eval_pq(fluid, ref_p, 0.0 if line_type == LineType.LIQUID else 1.0)
    t_ref = t_ref_st.t_c if t_ref_st else evap_tc
    vmin_eff = max(line_type.vmin, 6.0) if (riser and line_type != LineType.LIQUID) else line_type.vmin

    rows = []
    for nom, od, id_mm in COPPER_PIPES:
        dm = id_mm / 1000.0
        vel = m_flow / (rho * math.pi * dm * dm / 4.0)
        re = rho * vel * dm / mu
        f = 64.0 / re if re < 2300 else 0.25 / (math.log10(1.5e-6 / (3.7 * dm) + 5.74 / (re ** 0.9)) ** 2)
        dp_bar = (f * (max(0.5, eq_len_m) / dm) * (rho * vel * vel / 2.0)) / 1e5
        p_after = max(0.08, ref_p - dp_bar)
        t_after_st = eval_pq(fluid, p_after, 0.0 if line_type == LineType.LIQUID else 1.0)
        dt = abs(t_ref - (t_after_st.t_c if t_after_st else t_ref))
        status = "LOW" if vel < vmin_eff else ("HIGH" if vel > line_type.vmax else ("DP_HIGH" if dt > max_dt_k else "OK"))
        rows.append({
            "nom": nom, "od": od, "id": id_mm, "vel": vel, "dp": dp_bar, "dt": dt,
            "status": status, "rec": False
        })

    ok_rows = [r for r in rows if r["status"] == "OK"]
    best = min(ok_rows, key=lambda r: abs(r["vel"] - line_type.target)) if ok_rows else min(
        rows, key=lambda r: (max(0.0, vmin_eff - r["vel"]) * 4 + max(0.0, r["vel"] - line_type.vmax) * 3 + r["dt"] * 5)
    )
    for r in rows:
        r["rec"] = (r["nom"] == best["nom"])
    vis = [r for r in rows if 0.1 <= r["vel"] <= 45.0] or rows[:6]
    return {"rec": best, "rows": vis, "m_flow": m_flow}, None
