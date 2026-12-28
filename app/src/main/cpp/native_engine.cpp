#include <jni.h>
#include <android/log.h>
#include <cmath>
#include <cstring>
#include <functional>
#include <map>
#include <memory>
#include <mutex>
#include <sstream>
#include <string>
#include <vector>

#include "AbstractState.h"
#include "CoolProp.h"
#include "Backends/Helmholtz/MixtureParameters.h"

#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "RefEngine", __VA_ARGS__)

namespace {

std::mutex g_mutex;
std::string g_lastError;
bool g_mixingRulesApplied = false;
std::map<std::string, std::shared_ptr<CoolProp::AbstractState>> g_stateCache;

std::vector<std::string> splitComponents(const std::string& components) {
    std::vector<std::string> out;
    std::stringstream ss(components);
    std::string item;
    while (std::getline(ss, item, '&')) {
        if (!item.empty()) out.push_back(item);
    }
    return out;
}

void ensureSimpleMixingRules() {
    if (g_mixingRulesApplied) return;
    g_mixingRulesApplied = true;
    // R-515B (R1234ze(E) / R227ea) lacks a fitted binary interaction parameter in CoolProp v6.6.0 HEOS.
    try {
        CoolProp::apply_simple_mixing_rule("R1234ze(E)", "R227ea", "Lorentz-Berthelot");
    } catch (...) {
        // Ignore if already defined in newer CoolProp versions.
    }
}

void applyFallbackPairs(const std::string& components) {
    auto comps = splitComponents(components);
    for (size_t i = 0; i < comps.size(); ++i) {
        for (size_t j = i + 1; j < comps.size(); ++j) {
            try {
                CoolProp::apply_simple_mixing_rule(comps[i], comps[j], "Lorentz-Berthelot");
            } catch (...) {
                // Skip pairs that already have fitted parameters.
            }
        }
    }
}

std::vector<double> parseFractions(const std::string& csv) {
    std::vector<double> result;
    std::stringstream ss(csv);
    std::string item;
    while (std::getline(ss, item, ',')) {
        if (!item.empty()) {
            result.push_back(std::stod(item));
        }
    }
    return result;
}

/**
 * Returns a cached CoolProp AbstractState instance.
 * Automatically applies Lorentz-Berthelot mixing rules for pairs lacking HEOS BIP (e.g. R-515B),
 * and falls back to Peng-Robinson ("PR") cubic EOS if HEOS still fails to initialize.
 */
std::shared_ptr<CoolProp::AbstractState> getState(
    const std::string& components,
    const std::string& massFracsCsv
) {
    ensureSimpleMixingRules();

    const std::string key = components + "|" + massFracsCsv;
    auto it = g_stateCache.find(key);
    if (it != g_stateCache.end()) {
        return it->second;
    }

    std::shared_ptr<CoolProp::AbstractState> st;
    try {
        st.reset(CoolProp::AbstractState::factory("HEOS", components));
    } catch (const std::exception&) {
        try {
            applyFallbackPairs(components);
            st.reset(CoolProp::AbstractState::factory("HEOS", components));
        } catch (const std::exception&) {
            st.reset(CoolProp::AbstractState::factory("PR", components));
        }
    }

    if (!massFracsCsv.empty()) {
        auto fracs = parseFractions(massFracsCsv);
        if (!fracs.empty()) {
            st->set_mass_fractions(fracs);
        }
    }
    g_stateCache[key] = st;
    return st;
}

double safeCall(std::function<double()> fn) {
    try {
        double v = fn();
        return std::isfinite(v) ? v : NAN;
    } catch (...) {
        return NAN;
    }
}

void fillStateArray(CoolProp::AbstractState* st, double out[11]) {
    out[0] = safeCall([&] { return st->T() - 273.15; });      // T [C]
    out[1] = safeCall([&] { return st->p() / 1e5; });         // P [bar]
    out[2] = safeCall([&] { return st->rhomass(); });         // rho [kg/m3]
    out[3] = safeCall([&] { return st->hmass() / 1000.0; });  // h [kJ/kg]
    out[4] = safeCall([&] { return st->smass() / 1000.0; });  // s [kJ/kg/K]
    out[5] = safeCall([&] { return st->cpmass() / 1000.0; }); // cp [kJ/kg/K]
    out[6] = safeCall([&] { return st->viscosity() * 1e6; }); // mu [uPa*s]
    out[7] = safeCall([&] { return st->conductivity() * 1e3; }); // k [mW/m/K]
    out[8] = safeCall([&] { return st->Prandtl(); });         // Pr [-]
    out[9] = safeCall([&] { return st->surface_tension() * 1e3; }); // sigma [mN/m]
    out[10] = safeCall([&] { return st->Q(); });              // Q [0..1] in two-phase
}

std::string jstr(JNIEnv* env, jstring s) {
    if (!s) return "";
    const char* c = env->GetStringUTFChars(s, nullptr);
    std::string res(c ? c : "");
    if (c) env->ReleaseStringUTFChars(s, c);
    return res;
}

} // namespace

extern "C" {

/**
 * Input pair codes:
 * 0 = QT (value1 = Q [0..1], value2 = T [C])
 * 1 = PQ (value1 = P [bar], value2 = Q [0..1])
 * 2 = PT (value1 = P [bar], value2 = T [C])
 * 3 = PS (value1 = P [bar], value2 = s [kJ/kg/K])
 * 4 = HP (value1 = h [kJ/kg], value2 = P [bar])
 *
 * Returns double[10]: [T_C, P_bar, rho, h_kJkg, s_kJkgK, cp_kJkgK, mu_uPas, k_mWmK, Pr, sigma_mNm]
 * Or nullptr on failure.
 */
JNIEXPORT jdoubleArray JNICALL
Java_com_hvacr_refrigerantexpert_engine_CoolPropBridge_nativeEvalState(
    JNIEnv* env,
    jobject /* thiz */,
    jstring jComponents,
    jstring jMassFracs,
    jint pairCode,
    jdouble v1,
    jdouble v2
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    try {
        auto st = getState(jstr(env, jComponents), jstr(env, jMassFracs));
        switch (pairCode) {
            case 0:
                st->update(CoolProp::QT_INPUTS, v1, v2 + 273.15);
                break;
            case 1:
                st->update(CoolProp::PQ_INPUTS, v1 * 1e5, v2);
                break;
            case 2:
                st->update(CoolProp::PT_INPUTS, v1 * 1e5, v2 + 273.15);
                break;
            case 3:
                st->update(CoolProp::PSmass_INPUTS, v1 * 1e5, v2 * 1000.0);
                break;
            case 4:
                st->update(CoolProp::HmassP_INPUTS, v1 * 1000.0, v2 * 1e5);
                break;
            default:
                return nullptr;
        }
        double vals[11];
        fillStateArray(st.get(), vals);
        jdoubleArray out = env->NewDoubleArray(11);
        if (!out) return nullptr;
        env->SetDoubleArrayRegion(out, 0, 11, vals);
        return out;
    } catch (const std::exception& e) {
        g_lastError = e.what();
        LOGE("nativeEvalState error (pair=%d, v1=%.4f, v2=%.4f): %s", pairCode, v1, v2, e.what());
        return nullptr;
    }
}

JNIEXPORT jstring JNICALL
Java_com_hvacr_refrigerantexpert_engine_CoolPropBridge_nativeLastError(
    JNIEnv* env,
    jobject /* thiz */
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    return env->NewStringUTF(g_lastError.c_str());
}

/**
 * Returns critical properties: [T_crit_C, P_crit_bar, rho_crit, molar_mass_gmol]
 */
JNIEXPORT jdoubleArray JNICALL
Java_com_hvacr_refrigerantexpert_engine_CoolPropBridge_nativeCriticalProps(
    JNIEnv* env,
    jobject /* thiz */,
    jstring jComponents,
    jstring jMassFracs
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    try {
        auto st = getState(jstr(env, jComponents), jstr(env, jMassFracs));
        double vals[4] = {
            safeCall([&] { return st->T_critical() - 273.15; }),
            safeCall([&] { return st->p_critical() / 1e5; }),
            safeCall([&] { return st->rhomass_critical(); }),
            safeCall([&] { return st->molar_mass() * 1000.0; })
        };
        jdoubleArray out = env->NewDoubleArray(4);
        if (!out) return nullptr;
        env->SetDoubleArrayRegion(out, 0, 4, vals);
        return out;
    } catch (const std::exception& e) {
        LOGE("nativeCriticalProps error: %s", e.what());
        return nullptr;
    }
}

JNIEXPORT jstring JNICALL
Java_com_hvacr_refrigerantexpert_engine_CoolPropBridge_nativeVersion(
    JNIEnv* env,
    jobject /* thiz */
) {
    std::string v = CoolProp::get_global_param_string("version");
    return env->NewStringUTF(v.c_str());
}

} // extern "C"
