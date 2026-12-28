import csv
import sys
import matplotlib
matplotlib.use("QtAgg")
import matplotlib.pyplot as plt
from matplotlib.backends.backend_qtagg import FigureCanvasQTAgg as FigureCanvas
from matplotlib.figure import Figure

from PySide6.QtCore import Qt
from PySide6.QtWidgets import (
    QApplication, QCheckBox, QComboBox, QDoubleSpinBox, QFileDialog, QFormLayout,
    QGroupBox, QHBoxLayout, QHeaderView, QLabel, QLineEdit, QMainWindow, QMessageBox,
    QPushButton, QRadioButton, QSplitter, QTableWidget, QTableWidgetItem, QTabWidget,
    QVBoxLayout, QWidget,
)

from calculations import (
    CycleConfigType, CycleInput, LineType, LockMode, TempBasis,
    calculate_cycle, calculate_line_sizing,
)
from engine import (
    FLUIDS, FLUID_MAP, PressureMode, UnitConfig, UnitSystem,
    eval_pt, eval_qt,
)

plt.rcParams["font.sans-serif"] = ["Microsoft YaHei", "SimHei", "DejaVu Sans"]
plt.rcParams["axes.unicode_minus"] = False


class LogPhCanvas(FigureCanvas):
    def __init__(self):
        self.fig = Figure(figsize=(5.5, 4.0), dpi=100)
        self.ax = self.fig.add_subplot(111)
        super().__init__(self.fig)

    def plot_cycle(self, res, units: UnitConfig):
        self.ax.clear()
        if res is None or res.error_message or not res.loop_pts:
            self.ax.text(0.5, 0.5, res.error_message if res and res.error_message else "等待计算", ha="center", va="center")
            self.draw()
            return

        h_scale = 1.0 if units.system == UnitSystem.SI else 0.4299226
        p_scale = 1.0 if units.system == UnitSystem.SI else 14.5037738
        p_off = -1.01325 if units.pressure_mode == PressureMode.GAUGE else 0.0
        is_cascade = res.config_type == CycleConfigType.CASCADE and bool(res.high_loop_pts)

        if res.dome_liq and res.dome_vap:
            dome_h = [h * h_scale for h, _ in res.dome_liq] + [h * h_scale for h, _ in reversed(res.dome_vap)]
            dome_p = [max(0.05, (p + p_off) * p_scale) for _, p in res.dome_liq] + [max(0.05, (p + p_off) * p_scale) for _, p in reversed(res.dome_vap)]
            self.ax.plot(dome_h, dome_p, color="#64748b", linewidth=1.3, label=f"低温饱和线 ({res.fluid.display_name})" if is_cascade else "饱和线")

        if is_cascade and res.high_dome_liq and res.high_dome_vap:
            hd_h = [h * h_scale for h, _ in res.high_dome_liq] + [h * h_scale for h, _ in reversed(res.high_dome_vap)]
            hd_p = [max(0.05, (p + p_off) * p_scale) for _, p in res.high_dome_liq] + [max(0.05, (p + p_off) * p_scale) for _, p in reversed(res.high_dome_vap)]
            self.ax.plot(hd_h, hd_p, "--", color="#d97706", alpha=0.65, linewidth=1.2, label=f"高温饱和线 ({res.high_fluid.display_name})")

        lh = [h * h_scale for h, _ in res.loop_pts] + [res.loop_pts[0][0] * h_scale]
        lp = [max(0.05, (p + p_off) * p_scale) for _, p in res.loop_pts] + [max(0.05, (res.loop_pts[0][1] + p_off) * p_scale)]
        self.ax.plot(lh, lp, "-o", color="#0061a4", linewidth=2.0, markersize=5, label=f"低温循环 ({res.fluid.display_name})" if is_cascade else "制冷循环")

        for idx, (h, p) in enumerate(res.loop_pts):
            lbl = f"L{idx+1}" if is_cascade else (res.states[idx].code if idx < len(res.states) else str(idx + 1))
            self.ax.annotate(lbl, (h * h_scale, max(0.05, (p + p_off) * p_scale)), textcoords="offset points", xytext=(6, 4), fontsize=9, fontweight="bold")

        if is_cascade:
            hh = [h * h_scale for h, _ in res.high_loop_pts] + [res.high_loop_pts[0][0] * h_scale]
            hp = [max(0.05, (p + p_off) * p_scale) for _, p in res.high_loop_pts] + [max(0.05, (res.high_loop_pts[0][1] + p_off) * p_scale)]
            self.ax.plot(hh, hp, "-s", color="#d97706", linewidth=2.0, markersize=5, label=f"高温循环 ({res.high_fluid.display_name})")
            for idx, (h, p) in enumerate(res.high_loop_pts):
                self.ax.annotate(f"H{idx+1}", (h * h_scale, max(0.05, (p + p_off) * p_scale)), textcoords="offset points", xytext=(6, 4), fontsize=9, fontweight="bold", color="#b45309")
            self.ax.legend(fontsize=8, loc="upper left")

        self.ax.set_yscale("log")
        self.ax.grid(True, which="both", linestyle="--", alpha=0.35)
        self.ax.set_xlabel(f"比焓 h ({units.h_unit})")
        self.ax.set_ylabel(f"压力 P ({units.p_unit})")
        title = f"双级复叠 ({res.fluid.display_name} + {res.high_fluid.display_name}) log p-h 图" if is_cascade else f"{res.fluid.display_name} · {res.config_type.value} log p-h 图"
        self.ax.set_title(title, fontsize=10)
        self.fig.tight_layout()
        self.draw()


class MainWindow(QMainWindow):
    def __init__(self):
        super().__init__()
        self.setWindowTitle("制冷剂计算助手 (Windows 离线 CoolProp 版)")
        self.resize(1160, 760)
        self.units = UnitConfig()
        self.active_fluid = FLUID_MAP["R-410A"]

        central = QWidget()
        self.setCentralWidget(central)
        root = QVBoxLayout(central)

        # Top global bar
        top = QHBoxLayout()
        top.addWidget(QLabel("<b>当前制冷剂：</b>"))
        self.fluid_combo = QComboBox()
        for f in FLUIDS:
            self.fluid_combo.addItem(f"{f.display_name}  ({f.series} · {f.safety_class} · GWP {f.gwp})", f.id)
        self.fluid_combo.currentIndexChanged.connect(self._on_fluid_changed)
        top.addWidget(self.fluid_combo, 1)

        self.unit_btn = QPushButton("单位制：SI 国际制")
        self.unit_btn.clicked.connect(self._toggle_unit)
        top.addWidget(self.unit_btn)

        self.press_btn = QPushButton("压力：绝压 (a)")
        self.press_btn.clicked.connect(self._toggle_press)
        top.addWidget(self.press_btn)
        root.addLayout(top)

        self.tabs = QTabWidget()
        root.addWidget(self.tabs, 1)

        self._build_cycle_tab()
        self._build_sizing_tab()
        self._build_table_tab()
        self._build_fluids_tab()

        self._recompute_all()

    def _on_fluid_changed(self):
        fid = self.fluid_combo.currentData()
        self.active_fluid = FLUID_MAP[fid]
        self._recompute_all()

    def _toggle_unit(self):
        self.units.system = UnitSystem.IP if self.units.system == UnitSystem.SI else UnitSystem.SI
        self.unit_btn.setText(f"单位制：{'SI 国际制' if self.units.system == UnitSystem.SI else 'IP 英制'}")
        self._recompute_all()

    def _toggle_press(self):
        self.units.pressure_mode = PressureMode.GAUGE if self.units.pressure_mode == PressureMode.ABS else PressureMode.ABS
        self.press_btn.setText(f"压力：{'绝压 (a)' if self.units.pressure_mode == PressureMode.ABS else '表压 (g)'}")
        self._recompute_all()

    def _recompute_all(self):
        self._run_cycle()
        self._run_sizing()
        self._run_table()

    # ---------- TAB 1: CYCLES ----------
    def _build_cycle_tab(self):
        w = QWidget()
        layout = QHBoxLayout(w)
        splitter = QSplitter(Qt.Horizontal)
        layout.addWidget(splitter)

        # Left inputs
        left = QWidget()
        lf = QVBoxLayout(left)

        cfg_box = QGroupBox("循环构型与参数")
        form = QFormLayout(cfg_box)

        self.c_type = QComboBox()
        for ct in CycleConfigType:
            self.c_type.addItem(ct.value, ct)
        self.c_type.currentIndexChanged.connect(self._on_cycle_type_change)
        form.addRow("系统构型", self.c_type)

        self.c_evap = self._dspin(-80, 90, -5, 1)
        self.c_cond = self._dspin(-40, 150, 40, 1)
        self.c_sh = self._dspin(0, 40, 8, 1)
        self.c_sc = self._dspin(0, 40, 5, 1)
        form.addRow("蒸发温度 (°C)", self.c_evap)
        form.addRow("冷凝温度 (°C)", self.c_cond)
        form.addRow("吸气过热 (K)", self.c_sh)
        form.addRow("液态过冷 (K)", self.c_sc)

        self.c_basis = QComboBox()
        for b in TempBasis:
            self.c_basis.addItem(b.value, b)
        self.c_basis.currentIndexChanged.connect(self._run_cycle)
        form.addRow("滑移温标", self.c_basis)

        self.c_lock = QComboBox()
        for m in LockMode:
            self.c_lock.addItem(m.value, m)
        self.c_lock.currentIndexChanged.connect(self._on_lock_change)
        form.addRow("给定方式", self.c_lock)

        self.c_cap = self._dspin(0.1, 10000, 15, 1)
        self.c_disp = self._dspin(0.1, 10000, 25, 1)
        self.c_hdisp = self._dspin(0.1, 10000, 18, 1)
        form.addRow("冷量/热量 (kW)", self.c_cap)
        form.addRow("低温/单级排量 (m³/h)", self.c_disp)
        form.addRow("高温级排量 (m³/h)", self.c_hdisp)

        self.c_eta_is = self._dspin(0.35, 0.99, 0.72, 0.02)
        self.c_eta_vol = self._dspin(0.35, 1.00, 0.82, 0.02)
        self.c_ihx = self._dspin(0.0, 0.95, 0.65, 0.05)
        form.addRow("等熵效率", self.c_eta_is)
        form.addRow("容积效率", self.c_eta_vol)
        form.addRow("IHX 回热效率", self.c_ihx)

        self.c_high_fluid = QComboBox()
        for f in FLUIDS:
            self.c_high_fluid.addItem(f.display_name, f.id)
        self.c_high_fluid.setCurrentIndex(1)  # R-134a
        self.c_mid_t = self._dspin(-60, 60, -10, 1)
        self.c_hx_dt = self._dspin(1, 25, 5, 1)
        self.c_high_fluid.currentIndexChanged.connect(self._run_cycle)
        form.addRow("复叠高温冷媒", self.c_high_fluid)
        form.addRow("中间冷凝温度 (°C)", self.c_mid_t)
        form.addRow("复叠换热温差 (K)", self.c_hx_dt)

        lf.addWidget(cfg_box)
        lf.addStretch()
        splitter.addWidget(left)

        # Right results + log p-h + table
        right = QWidget()
        rv = QVBoxLayout(right)

        self.kpi_label = QLabel()
        self.kpi_label.setWordWrap(True)
        self.kpi_label.setStyleSheet("background:#f1f5f9;border:1px solid #cbd5e1;border-radius:8px;padding:10px;font-size:13px;")
        rv.addWidget(self.kpi_label)

        self.ph_canvas = LogPhCanvas()
        rv.addWidget(self.ph_canvas, 3)

        self.c_table = QTableWidget(0, 8)
        self.c_table.setHorizontalHeaderLabels(["点", "位置", "T", "P", "h", "s", "ρ", "干度 x"])
        self.c_table.horizontalHeader().setSectionResizeMode(QHeaderView.Stretch)
        rv.addWidget(self.c_table, 2)

        splitter.addWidget(right)
        splitter.setSizes([360, 780])
        self._on_cycle_type_change()
        self._on_lock_change()
        self.tabs.addTab(w, "循环计算")

    def _dspin(self, lo, hi, val, step):
        s = QDoubleSpinBox()
        s.setRange(lo, hi)
        s.setValue(val)
        s.setSingleStep(step)
        s.setDecimals(2)
        s.valueChanged.connect(self._run_cycle)
        return s

    def _on_cycle_type_change(self):
        ct = self.c_type.currentData()
        is_cas = ct == CycleConfigType.CASCADE
        self.c_high_fluid.setEnabled(is_cas)
        self.c_mid_t.setEnabled(is_cas)
        self.c_hx_dt.setEnabled(is_cas)
        self.c_ihx.setEnabled(ct == CycleConfigType.SINGLE_WITH_IHX)
        if not is_cas and self.c_lock.currentData() == LockMode.HIGH_DISPLACEMENT:
            self.c_lock.setCurrentIndex(1)
        self._run_cycle()

    def _on_lock_change(self):
        lm = self.c_lock.currentData()
        self.c_cap.setEnabled(lm == LockMode.CAPACITY)
        self.c_disp.setEnabled(lm == LockMode.DISPLACEMENT)
        self.c_hdisp.setEnabled(lm == LockMode.HIGH_DISPLACEMENT)
        self._run_cycle()

    def _run_cycle(self):
        inp = CycleInput(
            config_type=self.c_type.currentData(),
            evap_tc=self.c_evap.value(),
            cond_tc=self.c_cond.value(),
            superheat_k=self.c_sh.value(),
            subcooling_k=self.c_sc.value(),
            eta_is=self.c_eta_is.value(),
            eta_vol=self.c_eta_vol.value(),
            ihx_eff=self.c_ihx.value(),
            temp_basis=self.c_basis.currentData(),
            lock_mode=self.c_lock.currentData(),
            capacity_kw=self.c_cap.value(),
            displacement_m3h=self.c_disp.value(),
            cascade_high_fluid_id=self.c_high_fluid.currentData(),
            cascade_mid_tc=self.c_mid_t.value(),
            cascade_hx_approach_k=self.c_hx_dt.value(),
            high_displacement_m3h=self.c_hdisp.value(),
        )
        res = calculate_cycle(self.active_fluid, inp)
        u = self.units
        if res.error_message:
            self.kpi_label.setText(f"<b style='color:#b91c1c;'>提示：{res.error_message}</b>")
            self.c_table.setRowCount(0)
            self.ph_canvas.plot_cycle(res, u)
            return

        eer = res.cop_cooling * (3.4121416 if u.system == UnitSystem.IP else 1.0)
        line1 = (
            f"<b>制冷EER：</b><span style='color:#0061a4;'>{eer:.2f}</span> &nbsp;|&nbsp; "
            f"<b>制热COP：</b>{res.cop_heating:.2f} &nbsp;|&nbsp; "
            f"<b>压缩比：</b>{res.pressure_ratio:.2f} &nbsp;|&nbsp; "
            f"<b>排气温度：</b>{u.fmt_t(res.discharge_tc)} {u.t_unit}"
        )
        line2 = (
            f"<b>制冷量：</b>{u.fmt_cap(res.evap_cap_kw)} {u.cap_unit} &nbsp;|&nbsp; "
            f"<b>制热量：</b>{u.fmt_cap(res.cond_cap_kw)} {u.cap_unit} &nbsp;|&nbsp; "
            f"<b>{'总功耗' if inp.config_type == CycleConfigType.CASCADE else '功耗'}：</b>{u.fmt_cap(res.comp_work_kw)} {u.cap_unit}"
        )
        if inp.config_type == CycleConfigType.CASCADE:
            line3 = (
                f"<b>低温排量({res.fluid.display_name})：</b><span style='color:#0061a4;'>{u.fmt_disp(res.theoretical_disp_m3h)} {u.disp_unit}</span> &nbsp;|&nbsp; "
                f"<b>高温排量({res.high_fluid.display_name})：</b><span style='color:#0061a4;'>{u.fmt_disp(res.high_theoretical_disp_m3h)} {u.disp_unit}</span> &nbsp;|&nbsp; "
                f"<b>低/高节流干度：</b>{res.expansion_quality:.3f} / {res.high_expansion_quality:.3f}<br>"
                f"<b>低温制热量/循环量：</b>{u.fmt_cap(res.low_cond_cap_kw)} {u.cap_unit} / {u.fmt_flow(res.mass_flow_kgs)} {u.flow_unit} &nbsp;|&nbsp; "
                f"<b>高温制冷量/循环量：</b>{u.fmt_cap(res.high_evap_cap_kw)} {u.cap_unit} / {u.fmt_flow(res.high_mass_flow_kgs)} {u.flow_unit} &nbsp;|&nbsp; "
                f"<b>高温压比/排温：</b>{res.high_pressure_ratio:.2f} / {u.fmt_t(res.high_discharge_tc)} {u.t_unit}"
            )
        else:
            line3 = (
                f"<b>理论排量：</b>{u.fmt_disp(res.theoretical_disp_m3h)} {u.disp_unit} &nbsp;|&nbsp; "
                f"<b>质量流量：</b>{u.fmt_flow(res.mass_flow_kgs)} {u.flow_unit} &nbsp;|&nbsp; "
                f"<b>膨胀阀出口干度：</b>{res.expansion_quality:.3f}"
            )
        self.kpi_label.setText(f"{line1}<br>{line2}<br>{line3}")

        self.c_table.setHorizontalHeaderLabels(["点", "位置", f"T({u.t_unit})", f"P {u.p_unit}", f"h({u.h_unit})", f"s({u.s_unit})", f"ρ({u.rho_unit})", "干度 x"])
        self.c_table.setRowCount(len(res.states))
        for i, pt in enumerate(res.states):
            q_txt = f"{pt.state.quality:.3f}" if (pt.state.quality == pt.state.quality and 0.0 <= pt.state.quality <= 1.0) else "—"
            vals = [pt.code, pt.name, u.fmt_t(pt.state.t_c), u.fmt_p(pt.state.p_bar), u.fmt_h(pt.state.h_kj_kg), u.fmt_s(pt.state.s_kj_kg_k), u.fmt_rho(pt.state.rho_kg_m3), q_txt]
            for j, v in enumerate(vals):
                self.c_table.setItem(i, j, QTableWidgetItem(v))
        self.ph_canvas.plot_cycle(res, u)

    # ---------- TAB 2: LINE SIZING ----------
    def _build_sizing_tab(self):
        w = QWidget()
        layout = QVBoxLayout(w)
        top = QHBoxLayout()
        box = QGroupBox("管路参数")
        form = QFormLayout(box)

        self.s_type = QComboBox()
        for lt in LineType:
            self.s_type.addItem(lt.label, lt)
        self.s_type.currentIndexChanged.connect(self._on_ltype_change)
        form.addRow("管路类型", self.s_type)

        self.s_cap = QDoubleSpinBox(); self.s_cap.setRange(0.5, 5000); self.s_cap.setValue(18.0); self.s_cap.valueChanged.connect(self._run_sizing)
        self.s_len = QDoubleSpinBox(); self.s_len.setRange(0.5, 300); self.s_len.setValue(20.0); self.s_len.valueChanged.connect(self._run_sizing)
        self.s_evap = QDoubleSpinBox(); self.s_evap.setRange(-80, 90); self.s_evap.setValue(-5.0); self.s_evap.valueChanged.connect(self._run_sizing)
        self.s_cond = QDoubleSpinBox(); self.s_cond.setRange(-40, 150); self.s_cond.setValue(40.0); self.s_cond.valueChanged.connect(self._run_sizing)
        self.s_dt = QDoubleSpinBox(); self.s_dt.setRange(0.1, 10); self.s_dt.setValue(1.5); self.s_dt.setSingleStep(0.1); self.s_dt.valueChanged.connect(self._run_sizing)
        self.s_riser = QCheckBox("垂直上升管（提高最低回油流速要求）"); self.s_riser.stateChanged.connect(self._run_sizing)

        form.addRow("系统冷量 (kW)", self.s_cap)
        form.addRow("等效管长 (m)", self.s_len)
        form.addRow("蒸发温度 (°C)", self.s_evap)
        form.addRow("冷凝温度 (°C)", self.s_cond)
        form.addRow("允许温降 ΔT (K)", self.s_dt)
        form.addRow("", self.s_riser)

        self.s_rec = QLabel()
        self.s_rec.setStyleSheet("background:#eff6ff;border:1.5px solid #0061a4;border-radius:8px;padding:12px;font-size:14px;")
        top.addWidget(box, 1)
        top.addWidget(self.s_rec, 1)
        layout.addLayout(top)

        self.s_table = QTableWidget(0, 6)
        self.s_table.horizontalHeader().setSectionResizeMode(QHeaderView.Stretch)
        layout.addWidget(self.s_table, 1)
        self.tabs.addTab(w, "管径选型")

    def _on_ltype_change(self):
        lt = self.s_type.currentData()
        self.s_dt.setValue(lt.max_dt)
        self._run_sizing()

    def _run_sizing(self):
        lt = self.s_type.currentData()
        res, err = calculate_line_sizing(
            self.active_fluid, lt, self.s_evap.value(), self.s_cond.value(),
            8.0, 5.0, self.s_cap.value(), self.s_len.value(), self.s_dt.value(), self.s_riser.isChecked()
        )
        u = self.units
        if err or not res:
            self.s_rec.setText(f"<b style='color:#b91c1c;'>{err}</b>")
            self.s_table.setRowCount(0)
            return
        r = res["rec"]
        self.s_rec.setText(
            f"<b>推荐 ACR 铜管规格：</b><span style='font-size:20px;color:#0061a4;'>{r['nom']}</span><br>"
            f"外径 {r['od']} mm · 内径 {r['id']} mm<br>"
            f"实际流速：{u.fmt_vel(r['vel'])} {u.vel_unit} &nbsp;|&nbsp; 压降：{u.fmt_dp(r['dp'])} {u.dp_unit} &nbsp;|&nbsp; 等效温降：{u.fmt_dt(r['dt'])} {u.dt_unit}"
        )
        self.s_table.setHorizontalHeaderLabels(["规格", "外径/内径(mm)", f"流速({u.vel_unit})", f"压降({u.dp_unit})", f"ΔT({u.dt_unit})", "评估"])
        rows = res["rows"]
        self.s_table.setRowCount(len(rows))
        for i, row in enumerate(rows):
            lbl = "推荐" if row["rec"] else ("偏低" if row["status"] == "LOW" else ("偏高" if row["status"] == "HIGH" else ("压降大" if row["status"] == "DP_HIGH" else "可用")))
            vals = [row["nom"], f"{row['od']} / {row['id']}", u.fmt_vel(row["vel"]), u.fmt_dp(row["dp"]), u.fmt_dt(row["dt"]), lbl]
            for j, v in enumerate(vals):
                self.s_table.setItem(i, j, QTableWidgetItem(v))

    # ---------- TAB 3: PROPERTY TABLES ----------
    def _build_table_tab(self):
        w = QWidget()
        layout = QVBoxLayout(w)
        ctrl = QHBoxLayout()
        self.t_kind = QComboBox(); self.t_kind.addItems(["热力学物性", "输运物性"]); self.t_kind.currentIndexChanged.connect(self._run_table)
        self.t_phase = QComboBox(); self.t_phase.addItems(["饱和", "过热", "过冷"]); self.t_phase.currentIndexChanged.connect(self._run_table)
        self.t_start = QDoubleSpinBox(); self.t_start.setRange(-80, 150); self.t_start.setValue(-20); self.t_start.valueChanged.connect(self._run_table)
        self.t_end = QDoubleSpinBox(); self.t_end.setRange(-60, 165); self.t_end.setValue(40); self.t_end.valueChanged.connect(self._run_table)
        self.t_step = QDoubleSpinBox(); self.t_step.setRange(0.5, 50); self.t_step.setValue(5); self.t_step.valueChanged.connect(self._run_table)
        self.t_off = QDoubleSpinBox(); self.t_off.setRange(0.5, 80); self.t_off.setValue(10); self.t_off.valueChanged.connect(self._run_table)
        exp_btn = QPushButton("导出 CSV"); exp_btn.clicked.connect(self._export_csv)

        for lbl, wid in [("类型", self.t_kind), ("状态", self.t_phase), ("起始°C", self.t_start), ("结束°C", self.t_end), ("步长K", self.t_step), ("过热/过冷K", self.t_off)]:
            ctrl.addWidget(QLabel(lbl)); ctrl.addWidget(wid)
        ctrl.addWidget(exp_btn)
        layout.addLayout(ctrl)

        self.t_table = QTableWidget(0, 8)
        self.t_table.horizontalHeader().setSectionResizeMode(QHeaderView.Stretch)
        layout.addWidget(self.t_table, 1)
        self.tabs.addTab(w, "物性表")

    def _run_table(self):
        u = self.units
        is_thermo = self.t_kind.currentIndex() == 0
        phase = self.t_phase.currentIndex()
        t0, t1, step, off = self.t_start.value(), self.t_end.value(), max(0.5, self.t_step.value()), self.t_off.value()
        rows = []
        t, cnt = t0, 0
        while t <= t1 + 1e-6 and cnt < 200:
            if phase == 0:
                l = eval_qt(self.active_fluid, 0.0, t)
                v = eval_qt(self.active_fluid, 1.0, t)
                if l or v:
                    rows.append((t, (v or l).p_bar, l, v))
            elif phase == 1:
                sat = eval_qt(self.active_fluid, 1.0, t)
                if sat:
                    rows.append((t, sat.p_bar, None, eval_pt(self.active_fluid, sat.p_bar, sat.t_c + off)))
            else:
                sat = eval_qt(self.active_fluid, 0.0, t)
                if sat:
                    rows.append((t, sat.p_bar, eval_pt(self.active_fluid, sat.p_bar, sat.t_c - off), None))
            t += step
            cnt += 1

        if is_thermo:
            self.t_table.setColumnCount(8)
            self.t_table.setHorizontalHeaderLabels([f"T({u.t_unit})", f"P {u.p_unit}", f"h_l({u.h_unit})", f"h_v({u.h_unit})", f"s_l({u.s_unit})", f"s_v({u.s_unit})", f"ρ_l({u.rho_unit})", f"ρ_v({u.rho_unit})"])
            self.t_table.setRowCount(len(rows))
            for i, (tc, pb, l, v) in enumerate(rows):
                vals = [
                    u.fmt_t(tc), u.fmt_p(pb),
                    u.fmt_h(l.h_kj_kg) if l else "—", u.fmt_h(v.h_kj_kg) if v else "—",
                    u.fmt_s(l.s_kj_kg_k) if l else "—", u.fmt_s(v.s_kj_kg_k) if v else "—",
                    u.fmt_rho(l.rho_kg_m3) if l else "—", u.fmt_rho(v.rho_kg_m3) if v else "—",
                ]
                for j, val in enumerate(vals):
                    self.t_table.setItem(i, j, QTableWidgetItem(val))
        else:
            self.t_table.setColumnCount(7)
            self.t_table.setHorizontalHeaderLabels([f"T({u.t_unit})", f"P {u.p_unit}", "μ_l(μPa·s)", "μ_v(μPa·s)", "k_l(mW/mK)", "k_v(mW/mK)", "σ(mN/m)"])
            self.t_table.setRowCount(len(rows))
            for i, (tc, pb, l, v) in enumerate(rows):
                vals = [
                    u.fmt_t(tc), u.fmt_p(pb),
                    f"{l.mu_upas:.1f}" if l else "—", f"{v.mu_upas:.2f}" if v else "—",
                    f"{l.k_mw_mk:.1f}" if l else "—", f"{v.k_mw_mk:.2f}" if v else "—",
                    f"{l.sigma_mn_m:.2f}" if l else "—",
                ]
                for j, val in enumerate(vals):
                    self.t_table.setItem(i, j, QTableWidgetItem(val))

    def _export_csv(self):
        path, _ = QFileDialog.getSaveFileName(self, "导出物性表 CSV", f"{self.active_fluid.id}_table.csv", "CSV (*.csv)")
        if not path:
            return
        with open(path, "w", newline="", encoding="utf-8-sig") as f:
            w = csv.writer(f)
            headers = [self.t_table.horizontalHeaderItem(c).text() for c in range(self.t_table.columnCount())]
            w.writerow(headers)
            for r in range(self.t_table.rowCount()):
                w.writerow([self.t_table.item(r, c).text() if self.t_table.item(r, c) else "" for c in range(self.t_table.columnCount())])
        QMessageBox.information(self, "导出成功", f"已保存到：\n{path}")

    # ---------- TAB 4: FLUIDS ----------
    def _build_fluids_tab(self):
        w = QWidget()
        layout = QVBoxLayout(w)
        self.f_search = QLineEdit(); self.f_search.setPlaceholderText("搜索制冷剂（如 R-410A, R-515B, R-1233zd...）")
        self.f_search.textChanged.connect(self._filter_fluids)
        layout.addWidget(self.f_search)

        self.f_table = QTableWidget(0, 8)
        self.f_table.setHorizontalHeaderLabels(["制冷剂", "类型", "安全等级", "GWP", "沸点(°C)", "临界温度(°C)", "临界压力(bar)", "应用说明"])
        self.f_table.horizontalHeader().setSectionResizeMode(QHeaderView.Stretch)
        self.f_table.cellDoubleClicked.connect(self._pick_fluid_row)
        layout.addWidget(self.f_table, 1)
        layout.addWidget(QLabel("提示：双击任意行即可切换当前制冷剂。"))
        self._filter_fluids()
        self.tabs.addTab(w, "冷媒库 (14)")

    def _filter_fluids(self):
        q = self.f_search.text().strip().lower()
        items = [f for f in FLUIDS if not q or q in f.id.lower() or q in f.composition_desc.lower() or q in f.application_note.lower()]
        self.f_table.setRowCount(len(items))
        for i, f in enumerate(items):
            vals = [f.display_name, f.series, f.safety_class, str(f.gwp), f"{f.nbp_c}", f"{f.t_crit_c}", f"{f.p_crit_bar}", f.application_note]
            for j, v in enumerate(vals):
                self.f_table.setItem(i, j, QTableWidgetItem(v))

    def _pick_fluid_row(self, row, _col):
        fid = self.f_table.item(row, 0).text()
        idx = self.fluid_combo.findData(fid)
        if idx >= 0:
            self.fluid_combo.setCurrentIndex(idx)
            self.tabs.setCurrentIndex(0)


if __name__ == "__main__":
    app = QApplication(sys.argv)
    app.setStyle("Fusion")
    win = MainWindow()
    win.show()
    sys.exit(app.exec())
