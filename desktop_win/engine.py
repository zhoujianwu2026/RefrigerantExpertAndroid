from dataclasses import dataclass
from enum import Enum
import math
from typing import Dict, List, Optional, Tuple

import CoolProp.CoolProp as CP

_MIXING_APPLIED = False


def ensure_mixing_rules() -> None:
    global _MIXING_APPLIED
    if _MIXING_APPLIED:
        return
    _MIXING_APPLIED = True
    try:
        CP.apply_simple_mixing_rule("R1234ze(E)", "R227ea", "Lorentz-Berthelot")
    except Exception:
        pass


@dataclass(frozen=True)
class RefrigerantSpec:
    id: str
    display_name: str
    series: str
    safety_class: str
    gwp: int
    odp: float
    approx_glide_k: float
    nbp_c: float
    t_crit_c: float
    p_crit_bar: float
    components: str
    mass_fracs: Tuple[float, ...] = ()
    composition_desc: str = ""
    application_note: str = ""

    @property
    def is_blend_with_glide(self) -> bool:
        return self.approx_glide_k >= 0.3


FLUIDS: List[RefrigerantSpec] = [
    RefrigerantSpec("R-410A", "R-410A", "HFC 伪纯质", "A1", 2088, 0.0, 0.1, -51.4, 71.3, 49.0, "R410A", (), "R-32 50% / R-125 50% (伪纯质EOS)", "商用空调 / 热泵主力工质"),
    RefrigerantSpec("R-134a", "R-134a", "HFC 纯质", "A1", 1430, 0.0, 0.0, -26.1, 101.1, 40.6, "R134a", (), "纯质 HFC-134a", "冷水机组 / 车载空调 / 中高温热泵"),
    RefrigerantSpec("R-407C", "R-407C", "HFC 伪纯质", "A1", 1774, 0.0, 7.4, -43.6, 86.2, 46.2, "R407C", (), "R-32 23% / R-125 25% / R-134a 52% (伪纯质EOS)", "R-22 常见替代（含较大温度滑移）"),
    RefrigerantSpec("R-32", "R-32", "HFC 纯质", "A2L", 675, 0.0, 0.0, -51.7, 78.1, 57.8, "R32", (), "纯质 HFC-32", "高能效家用/轻商空调及热泵"),
    RefrigerantSpec("R-22", "R-22", "HCFC 纯质", "A1", 1810, 0.055, 0.0, -40.8, 96.1, 49.9, "R22", (), "纯质 HCFC-22", "传统空调与冷冻设备（对比基准）"),
    RefrigerantSpec("R-404A", "R-404A", "HFC 伪纯质", "A1", 3922, 0.0, 0.7, -46.2, 72.1, 37.3, "R404A", (), "R-125 44% / R-143a 52% / R-134a 4% (伪纯质EOS)", "传统低温冷链 / 冷库机组"),
    RefrigerantSpec("R-142b", "R-142b", "HCFC 纯质", "A2", 2310, 0.065, 0.0, -9.1, 137.1, 40.6, "R142b", (), "纯质 HCFC-142b", "高温热泵 / 工业余热回收"),
    RefrigerantSpec("R-245fa", "R-245fa", "HFC 纯质", "B1", 1030, 0.0, 0.0, 15.1, 153.9, 36.5, "R245fa", (), "纯质 HFC-245fa", "高温热泵 / ORC / 离心机"),
    RefrigerantSpec("R-515B", "R-515B", "HFO 混合", "A1", 299, 0.0, 0.05, -18.7, 108.7, 35.6, "R1234ze(E)&R227ea", (0.911, 0.089), "R-1234ze(E) 91.1% / R-227ea 8.9%", "R-134a 低 GWP 不可燃替代"),
    RefrigerantSpec("R-1233zd(E)", "R-1233zd(E)", "HFO 低压", "A1", 1, 0.0003, 0.0, 18.3, 166.5, 36.2, "R1233zd(E)", (), "纯质 HFO-1233zd(E)", "低压离心冷水机 / 超高温热泵 / ORC"),
    RefrigerantSpec("R-449A", "R-449A", "HFO/HFC 混合", "A1", 1397, 0.0, 5.5, -46.0, 81.5, 44.5, "R32&R125&R1234yf&R134a", (0.243, 0.247, 0.253, 0.257), "R-32/125/1234yf/134a", "Opteon™ XP40 · R-404A 低 GWP 替代"),
    RefrigerantSpec("R-513A", "R-513A", "HFO/HFC 共沸", "A1", 631, 0.0, 0.05, -29.2, 96.5, 37.7, "R134a&R1234yf", (0.44, 0.56), "R-134a 44% / R-1234yf 56%", "Opteon™ XP10 · R-134a 不可燃替代"),
    RefrigerantSpec("R-1234yf", "R-1234yf", "HFO 纯质", "A2L", 4, 0.0, 0.0, -29.5, 94.7, 33.8, "R1234yf", (), "纯质 HFO-1234yf", "Opteon™ XL10 · 超低 GWP 工质"),
    RefrigerantSpec("R-454B", "R-454B", "HFO/HFC 混合", "A2L", 466, 0.0, 1.5, -50.9, 77.0, 52.7, "R32&R1234yf", (0.689, 0.311), "R-32 68.9% / R-1234yf 31.1%", "Opteon™ XL41 · R-410A 低 GWP 替代"),
]

FLUID_MAP: Dict[str, RefrigerantSpec] = {f.id: f for f in FLUIDS}
_STATE_CACHE: Dict[str, CP.AbstractState] = {}
LAST_ERROR: str = ""


@dataclass
class FluidState:
    t_c: float
    p_bar: float
    rho_kg_m3: float
    h_kj_kg: float
    s_kj_kg_k: float
    cp_kj_kg_k: float
    mu_upas: float
    k_mw_mk: float
    prandtl: float
    sigma_mn_m: float
    quality: float = float("nan")


def _get_state(fluid: RefrigerantSpec) -> CP.AbstractState:
    ensure_mixing_rules()
    key = fluid.id
    if key in _STATE_CACHE:
        return _STATE_CACHE[key]
    try:
        st = CP.AbstractState("HEOS", fluid.components)
    except Exception:
        comps = [c for c in fluid.components.split("&") if c]
        for i in range(len(comps)):
            for j in range(i + 1, len(comps)):
                try:
                    CP.apply_simple_mixing_rule(comps[i], comps[j], "Lorentz-Berthelot")
                except Exception:
                    pass
        try:
            st = CP.AbstractState("HEOS", fluid.components)
        except Exception:
            st = CP.AbstractState("PR", fluid.components)
    if fluid.mass_fracs:
        st.set_mass_fractions(list(fluid.mass_fracs))
    _STATE_CACHE[key] = st
    return st


def _safe(fn) -> float:
    try:
        v = float(fn())
        return v if math.isfinite(v) else float("nan")
    except Exception:
        return float("nan")


def _extract(st: CP.AbstractState) -> FluidState:
    q = _safe(st.Q)
    return FluidState(
        t_c=_safe(lambda: st.T() - 273.15),
        p_bar=_safe(lambda: st.p() / 1e5),
        rho_kg_m3=_safe(st.rhomass),
        h_kj_kg=_safe(lambda: st.hmass() / 1000.0),
        s_kj_kg_k=_safe(lambda: st.smass() / 1000.0),
        cp_kj_kg_k=_safe(lambda: st.cpmass() / 1000.0),
        mu_upas=_safe(lambda: st.viscosity() * 1e6),
        k_mw_mk=_safe(lambda: st.conductivity() * 1e3),
        prandtl=_safe(st.Prandtl),
        sigma_mn_m=_safe(lambda: st.surface_tension() * 1e3),
        quality=q if (math.isfinite(q) and 0.0 <= q <= 1.0) else float("nan"),
    )


def eval_qt(fluid: RefrigerantSpec, q: float, t_c: float) -> Optional[FluidState]:
    global LAST_ERROR
    try:
        st = _get_state(fluid)
        st.update(CP.QT_INPUTS, q, t_c + 273.15)
        res = _extract(st)
        return res if math.isfinite(res.p_bar) else None
    except Exception as e:
        LAST_ERROR = str(e)
        return None


def eval_pq(fluid: RefrigerantSpec, p_bar: float, q: float) -> Optional[FluidState]:
    global LAST_ERROR
    try:
        st = _get_state(fluid)
        st.update(CP.PQ_INPUTS, p_bar * 1e5, q)
        res = _extract(st)
        return res if math.isfinite(res.t_c) else None
    except Exception as e:
        LAST_ERROR = str(e)
        return None


def eval_pt(fluid: RefrigerantSpec, p_bar: float, t_c: float) -> Optional[FluidState]:
    global LAST_ERROR
    try:
        st = _get_state(fluid)
        st.update(CP.PT_INPUTS, p_bar * 1e5, t_c + 273.15)
        res = _extract(st)
        return res if math.isfinite(res.h_kj_kg) else None
    except Exception as e:
        LAST_ERROR = str(e)
        return None


def _bisect_pq(fluid: RefrigerantSpec, p_bar: float, target: float, prop) -> Optional[FluidState]:
    lo, hi = 0.0, 1.0
    best, best_err = None, float("inf")
    for _ in range(24):
        mid = 0.5 * (lo + hi)
        st = eval_pq(fluid, p_bar, mid)
        if st is None:
            continue
        v = prop(st)
        if not math.isfinite(v):
            continue
        err = abs(v - target)
        if err < best_err:
            best_err, best = err, st
        if err < 1e-4:
            return st
        if v < target:
            lo = mid
        else:
            hi = mid
    return best


def _bisect_pt(
    fluid: RefrigerantSpec, p_bar: float, target: float, t_lo: float, t_hi: float, prop,
    lo_fb: Optional[FluidState] = None, hi_fb: Optional[FluidState] = None
) -> Optional[FluidState]:
    s_lo = eval_pt(fluid, p_bar, t_lo) or lo_fb
    s_hi = eval_pt(fluid, p_bar, t_hi) or hi_fb
    for _ in range(3):
        if s_hi is not None and math.isfinite(prop(s_hi)) and prop(s_hi) < target:
            t_hi += 100.0
            s_hi = eval_pt(fluid, p_bar, t_hi)
    if s_lo is None or s_hi is None:
        return None
    v0, v1 = prop(s_lo), prop(s_hi)
    if not (math.isfinite(v0) and math.isfinite(v1)):
        return None
    if target < v0 - 0.05 or target > v1 + 0.05:
        return None
    lo, hi = t_lo, t_hi
    best = s_lo if abs(v0 - target) < abs(v1 - target) else s_hi
    best_err = min(abs(v0 - target), abs(v1 - target))
    for _ in range(28):
        mid = 0.5 * (lo + hi)
        st = eval_pt(fluid, p_bar, mid)
        if st is None:
            continue
        v = prop(st)
        if not math.isfinite(v):
            continue
        err = abs(v - target)
        if err < best_err:
            best_err, best = err, st
        if err < 1e-4 or abs(hi - lo) < 1e-3:
            return st
        if v < target:
            lo = mid
        else:
            hi = mid
    return best


def resolve_ps(fluid: RefrigerantSpec, p_bar: float, target_s: float) -> Optional[FluidState]:
    global LAST_ERROR
    try:
        st = _get_state(fluid)
        st.update(CP.PSmass_INPUTS, p_bar * 1e5, target_s * 1000.0)
        res = _extract(st)
        if math.isfinite(res.s_kj_kg_k) and abs(res.s_kj_kg_k - target_s) < 0.005:
            return res
    except Exception as e:
        LAST_ERROR = str(e)

    bub = eval_pq(fluid, p_bar, 0.0)
    dew = eval_pq(fluid, p_bar, 1.0)
    if bub and dew and math.isfinite(bub.s_kj_kg_k) and math.isfinite(dew.s_kj_kg_k):
        if bub.s_kj_kg_k <= target_s <= dew.s_kj_kg_k:
            return _bisect_pq(fluid, p_bar, target_s, lambda s: s.s_kj_kg_k)
        elif target_s > dew.s_kj_kg_k:
            return _bisect_pt(fluid, p_bar, target_s, dew.t_c + 0.25, dew.t_c + 240.0, lambda s: s.s_kj_kg_k, lo_fb=dew)
        else:
            return _bisect_pt(fluid, p_bar, target_s, bub.t_c - 120.0, bub.t_c - 0.25, lambda s: s.s_kj_kg_k, hi_fb=bub)
    return _bisect_pt(fluid, p_bar, target_s, fluid.t_crit_c - 20.0, fluid.t_crit_c + 240.0, lambda s: s.s_kj_kg_k)


def resolve_hp(fluid: RefrigerantSpec, target_h: float, p_bar: float) -> Optional[FluidState]:
    global LAST_ERROR
    try:
        st = _get_state(fluid)
        st.update(CP.HmassP_INPUTS, target_h * 1000.0, p_bar * 1e5)
        res = _extract(st)
        if math.isfinite(res.h_kj_kg) and abs(res.h_kj_kg - target_h) < 0.25:
            return res
    except Exception as e:
        LAST_ERROR = str(e)

    bub = eval_pq(fluid, p_bar, 0.0)
    dew = eval_pq(fluid, p_bar, 1.0)
    if bub and dew and math.isfinite(bub.h_kj_kg) and math.isfinite(dew.h_kj_kg):
        if bub.h_kj_kg <= target_h <= dew.h_kj_kg:
            return _bisect_pq(fluid, p_bar, target_h, lambda s: s.h_kj_kg)
        elif target_h > dew.h_kj_kg:
            return _bisect_pt(fluid, p_bar, target_h, dew.t_c + 0.25, dew.t_c + 280.0, lambda s: s.h_kj_kg, lo_fb=dew)
        else:
            return _bisect_pt(fluid, p_bar, target_h, bub.t_c - 140.0, bub.t_c - 0.25, lambda s: s.h_kj_kg, hi_fb=bub)
    return _bisect_pt(fluid, p_bar, target_h, fluid.t_crit_c - 20.0, fluid.t_crit_c + 280.0, lambda s: s.h_kj_kg)


class UnitSystem(Enum):
    SI = "SI"
    IP = "IP"


class PressureMode(Enum):
    ABS = "绝压"
    GAUGE = "表压"


@dataclass
class UnitConfig:
    system: UnitSystem = UnitSystem.SI
    pressure_mode: PressureMode = PressureMode.ABS

    @property
    def t_unit(self) -> str:
        return "°C" if self.system == UnitSystem.SI else "°F"

    @property
    def dt_unit(self) -> str:
        return "K" if self.system == UnitSystem.SI else "°R"

    @property
    def p_unit(self) -> str:
        base = "bar" if self.system == UnitSystem.SI else "psi"
        suf = "(a)" if self.pressure_mode == PressureMode.ABS else "(g)"
        return f"{base}{suf}"

    @property
    def dp_unit(self) -> str:
        return "bar" if self.system == UnitSystem.SI else "psi"

    @property
    def h_unit(self) -> str:
        return "kJ/kg" if self.system == UnitSystem.SI else "Btu/lb"

    @property
    def s_unit(self) -> str:
        return "kJ/(kg·K)" if self.system == UnitSystem.SI else "Btu/(lb·°R)"

    @property
    def rho_unit(self) -> str:
        return "kg/m³" if self.system == UnitSystem.SI else "lb/ft³"

    @property
    def cap_unit(self) -> str:
        return "kW" if self.system == UnitSystem.SI else "kBtu/h"

    @property
    def flow_unit(self) -> str:
        return "kg/s" if self.system == UnitSystem.SI else "lb/h"

    @property
    def disp_unit(self) -> str:
        return "m³/h" if self.system == UnitSystem.SI else "CFM"

    @property
    def vel_unit(self) -> str:
        return "m/s" if self.system == UnitSystem.SI else "ft/s"

    def fmt_t(self, tc: float) -> str:
        return "—" if not math.isfinite(tc) else f"{(tc if self.system == UnitSystem.SI else tc * 9 / 5 + 32):.1f}"

    def fmt_dt(self, dt: float) -> str:
        return "—" if not math.isfinite(dt) else f"{(dt if self.system == UnitSystem.SI else dt * 9 / 5):.2f}"

    def fmt_p(self, p_abs: float) -> str:
        if not math.isfinite(p_abs):
            return "—"
        p = p_abs - 1.01325 if self.pressure_mode == PressureMode.GAUGE else p_abs
        return f"{p:.2f}" if self.system == UnitSystem.SI else f"{(p * 14.5037738):.1f}"

    def fmt_dp(self, dp: float) -> str:
        return "—" if not math.isfinite(dp) else (f"{dp:.3f}" if self.system == UnitSystem.SI else f"{(dp * 14.5037738):.2f}")

    def fmt_h(self, h: float) -> str:
        return "—" if not math.isfinite(h) else f"{(h if self.system == UnitSystem.SI else h * 0.4299226):.1f}"

    def fmt_s(self, s: float) -> str:
        return "—" if not math.isfinite(s) else f"{(s if self.system == UnitSystem.SI else s * 0.2388459):.4f}"

    def fmt_rho(self, rho: float) -> str:
        return "—" if not math.isfinite(rho) else (f"{rho:.2f}" if self.system == UnitSystem.SI else f"{(rho * 0.062428):.3f}")

    def fmt_cap(self, kw: float) -> str:
        return "—" if not math.isfinite(kw) else f"{(kw if self.system == UnitSystem.SI else kw * 3.4121416):.2f}"

    def fmt_flow(self, kgs: float) -> str:
        return "—" if not math.isfinite(kgs) else (f"{kgs:.4f}" if self.system == UnitSystem.SI else f"{(kgs * 7936.6414):.1f}")

    def fmt_disp(self, m3h: float) -> str:
        return "—" if not math.isfinite(m3h) else f"{(m3h if self.system == UnitSystem.SI else m3h * 0.5885778):.2f}"

    def fmt_vel(self, ms: float) -> str:
        return "—" if not math.isfinite(ms) else f"{(ms if self.system == UnitSystem.SI else ms * 3.28084):.2f}"
