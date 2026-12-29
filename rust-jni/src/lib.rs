use aurora_core::config::{ClientConfig, ConfigStore};
use aurora_core::profile::ProfileStore;
use aurora_core::Core;
use std::ffi::{c_char, CStr, CString};
use std::panic;
use std::path::PathBuf;
use std::sync::{Mutex, OnceLock};

#[cfg(target_os = "linux")]
mod linux_tray;

static CORE: OnceLock<Core> = OnceLock::new();
static STORAGE_PATH: Mutex<Option<PathBuf>> = Mutex::new(None);

fn core() -> &'static Core {
    CORE.get_or_init(Core::new)
}

fn extract_panic_msg(e: Box<dyn std::any::Any + Send>) -> String {
    if let Some(s) = e.downcast_ref::<&str>() {
        (*s).to_string()
    } else if let Some(s) = e.downcast_ref::<String>() {
        s.clone()
    } else {
        "неизвестная паника в ядре".into()
    }
}

fn guard_json<F: FnOnce() -> String + panic::UnwindSafe>(f: F) -> *mut c_char {
    let text = match panic::catch_unwind(f) {
        Ok(s) => s,
        Err(e) => err_json(&extract_panic_msg(e)),
    };
    to_cstring(text)
}

fn guard_code<F: FnOnce() -> Result<(), String> + panic::UnwindSafe>(f: F) -> i32 {
    match panic::catch_unwind(f) {
        Ok(Ok(())) => 0,
        Ok(Err(_)) | Err(_) => -1,
    }
}

fn err_json(message: &str) -> String {
    serde_json::json!({ "error": message }).to_string()
}

unsafe fn to_str(ptr: *const c_char) -> String {
    if ptr.is_null() {
        String::new()
    } else {
        CStr::from_ptr(ptr).to_string_lossy().into_owned()
    }
}

fn to_cstring(s: String) -> *mut c_char {
    match CString::new(s) {
        Ok(c) => c.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

fn storage_dir() -> Option<PathBuf> {
    STORAGE_PATH
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .clone()
}

fn profile_store() -> Option<ProfileStore> {
    storage_dir().map(|p| ProfileStore::new(p.join("profiles.json")))
}

fn config_store() -> Option<ConfigStore> {
    storage_dir().map(|p| ConfigStore::new(p.join("config.json")))
}

#[no_mangle]
pub unsafe extern "C" fn aurora_init(storage_path: *const c_char) -> i32 {
    guard_code(|| {
        let path = unsafe { to_str(storage_path) };
        if !path.is_empty() {
            *STORAGE_PATH.lock().unwrap_or_else(|e| e.into_inner()) = Some(PathBuf::from(path));
        }
        if let Some(store) = profile_store() {
            core()
                .load_profiles(&store)
                .map_err(|e| format!("load profiles: {e}"))?;
        }
        if let Some(cfg_store) = config_store() {
            core()
                .load_config(&cfg_store)
                .map_err(|e| format!("load config: {e}"))?;
        }
        Ok(())
    })
}

#[no_mangle]
pub unsafe extern "C" fn aurora_import(text: *const c_char) -> *mut c_char {
    let text = unsafe { to_str(text) };
    guard_json(|| {
        let result = core().import(&text);
        serde_json::json!({
            "imported": result.profiles.len(),
            "errors": result
                .errors
                .iter()
                .map(|e| format!("{}: {}", e.input, e.reason))
                .collect::<Vec<_>>(),
        })
        .to_string()
    })
}

#[no_mangle]
pub unsafe extern "C" fn aurora_add_profile(profile_json: *const c_char) -> *mut c_char {
    let raw = unsafe { to_str(profile_json) };
    guard_json(
        || match serde_json::from_str::<aurora_core::profile::Profile>(&raw) {
            Ok(p) => serde_json::json!({ "index": core().add_profile(p) }).to_string(),
            Err(e) => err_json(&format!("parse profile: {e}")),
        },
    )
}

#[no_mangle]
pub extern "C" fn aurora_remove_profile(index: usize) -> *mut c_char {
    guard_json(|| serde_json::json!({ "removed": core().remove_profile(index) }).to_string())
}

#[no_mangle]
pub extern "C" fn aurora_activate(index: usize) -> *mut c_char {
    guard_json(|| match core().activate(index) {
        Ok(()) => serde_json::json!({ "ok": true }).to_string(),
        Err(e) => err_json(&e),
    })
}

#[no_mangle]
pub extern "C" fn aurora_deactivate() -> i32 {
    guard_code(|| {
        core().deactivate();
        Ok(())
    })
}

#[no_mangle]
pub extern "C" fn aurora_snapshot() -> *mut c_char {
    guard_json(|| {
        let snap = core().snapshot();
        serde_json::json!({
            "profiles": snap.profiles,
            "active": snap.active,
            "config": snap.config,
        })
        .to_string()
    })
}

#[no_mangle]
pub unsafe extern "C" fn aurora_update_config(config_json: *const c_char) -> i32 {
    let raw = unsafe { to_str(config_json) };
    guard_code(|| {
        let cfg = serde_json::from_str::<ClientConfig>(&raw)
            .map_err(|e| format!("parse config: {e}"))?;
        core().update_config(cfg);
        if let Some(cfg_store) = config_store() {
            core()
                .save_config(&cfg_store)
                .map_err(|e| format!("save config: {e}"))?;
        }
        Ok(())
    })
}

#[no_mangle]
pub extern "C" fn aurora_save_profiles() -> i32 {
    guard_code(|| {
        let store = profile_store().ok_or_else(|| "путь хранилища не задан".to_string())?;
        core()
            .save_profiles(&store)
            .map_err(|e| format!("save: {e}"))
    })
}

#[no_mangle]
pub unsafe extern "C" fn aurora_free_string(ptr: *mut c_char) {
    if !ptr.is_null() {
        unsafe { drop(CString::from_raw(ptr)) };
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    unsafe fn take_and_free(ptr: *mut c_char) -> String {
        assert!(!ptr.is_null());
        let s = CStr::from_ptr(ptr).to_string_lossy().into_owned();
        aurora_free_string(ptr);
        s
    }

    #[test]
    fn jni_lifecycle_and_error_codes() {
        let dir = std::env::temp_dir().join(format!("aurora_jni_test_{}", std::process::id()));
        let dir_c = CString::new(dir.to_string_lossy().as_ref()).unwrap();

        unsafe {
            assert_eq!(aurora_init(dir_c.as_ptr()), 0);

            let bad_cfg = CString::new("{invalid").unwrap();
            assert_eq!(aurora_update_config(bad_cfg.as_ptr()), -1);

            let link = CString::new("vless://u@1.2.3.4:443#TestNode").unwrap();
            let import_res = take_and_free(aurora_import(link.as_ptr()));
            assert!(import_res.contains("\"imported\":1"));

            let act_res = take_and_free(aurora_activate(0));
            assert!(act_res.contains("\"ok\":true"));

            assert_eq!(aurora_save_profiles(), 0);

            let snap = take_and_free(aurora_snapshot());
            assert!(snap.contains("TestNode"));
            assert!(snap.contains("\"active\":0"));

            let cfg = ClientConfig {
                liquid_glass: false,
                ..ClientConfig::default()
            };
            let cfg_c = CString::new(serde_json::to_string(&cfg).unwrap()).unwrap();
            assert_eq!(aurora_update_config(cfg_c.as_ptr()), 0);
            assert!(dir.join("config.json").exists());
            assert!(dir.join("profiles.json").exists());

            assert_eq!(aurora_deactivate(), 0);

            // Edge cases: null pointers, bad JSON, out-of-bounds activation/removal
            let null_import = take_and_free(aurora_import(std::ptr::null()));
            assert!(null_import.contains("\"imported\":0"));

            let bad_profile = CString::new("{not_a_profile").unwrap();
            let add_err = take_and_free(aurora_add_profile(bad_profile.as_ptr()));
            assert!(add_err.contains("\"error\""));

            let oob_act = take_and_free(aurora_activate(999_999));
            assert!(oob_act.contains("\"error\""));

            let oob_rem = take_and_free(aurora_remove_profile(999_999));
            assert!(oob_rem.contains("\"removed\":false"));
        }

        let _ = std::fs::remove_dir_all(&dir);
    }
}

#[cfg(any(target_os = "windows", target_os = "linux"))]
mod desktop_jni {
    use super::*;
    use jni::objects::{JByteArray, JClass, JString};
    use jni::sys::{jboolean, jint, jlong, jstring, JNI_FALSE};
    #[cfg(target_os = "linux")]
    use jni::sys::JNI_TRUE;
    use jni::JNIEnv;

    fn jstr_to_cstring(env: &mut JNIEnv, s: JString) -> CString {
        let rust_str: String = env.get_string(&s).map(|g| g.into()).unwrap_or_default();
        CString::new(rust_str).unwrap_or_else(|_| CString::new("").unwrap())
    }

    unsafe fn consume_ptr_to_jstring(env: &mut JNIEnv, ptr: *mut c_char) -> jstring {
        if ptr.is_null() {
            return env
                .new_string("{\"error\":\"null response from core\"}")
                .map(|s| s.into_raw())
                .unwrap_or(std::ptr::null_mut());
        }
        let s = CStr::from_ptr(ptr).to_string_lossy().into_owned();
        aurora_free_string(ptr);
        env.new_string(s)
            .map(|js| js.into_raw())
            .unwrap_or(std::ptr::null_mut())
    }

    fn code_to_jstring(env: &mut JNIEnv, code: i32, err: &str) -> jstring {
        let msg = if code == 0 {
            "{\"ok\":true}".to_string()
        } else {
            format!("{{\"error\":\"{err}\"}}")
        };
        env.new_string(msg)
            .map(|js| js.into_raw())
            .unwrap_or(std::ptr::null_mut())
    }

    #[no_mangle]
    pub unsafe extern "system" fn Java_com_aurora_proxy_jni_AuroraCore_nativeInit(
        mut env: JNIEnv,
        _class: JClass,
        storage_path: JString,
    ) -> jstring {
        let c = jstr_to_cstring(&mut env, storage_path);
        let rc = aurora_init(c.as_ptr());
        code_to_jstring(&mut env, rc, "aurora_init failed")
    }

    #[no_mangle]
    pub unsafe extern "system" fn Java_com_aurora_proxy_jni_AuroraCore_nativeImport(
        mut env: JNIEnv,
        _class: JClass,
        text: JString,
    ) -> jstring {
        let c = jstr_to_cstring(&mut env, text);
        consume_ptr_to_jstring(&mut env, aurora_import(c.as_ptr()))
    }

    #[no_mangle]
    pub unsafe extern "system" fn Java_com_aurora_proxy_jni_AuroraCore_nativeAddProfile(
        mut env: JNIEnv,
        _class: JClass,
        profile_json: JString,
    ) -> jstring {
        let c = jstr_to_cstring(&mut env, profile_json);
        consume_ptr_to_jstring(&mut env, aurora_add_profile(c.as_ptr()))
    }

    #[no_mangle]
    pub unsafe extern "system" fn Java_com_aurora_proxy_jni_AuroraCore_nativeRemoveProfile(
        mut env: JNIEnv,
        _class: JClass,
        index: jint,
    ) -> jstring {
        if index < 0 {
            return env
                .new_string("{\"error\":\"invalid index\"}")
                .map(|s| s.into_raw())
                .unwrap_or(std::ptr::null_mut());
        }
        consume_ptr_to_jstring(&mut env, aurora_remove_profile(index as usize))
    }

    #[no_mangle]
    pub unsafe extern "system" fn Java_com_aurora_proxy_jni_AuroraCore_nativeActivate(
        mut env: JNIEnv,
        _class: JClass,
        index: jint,
    ) -> jstring {
        if index < 0 {
            return env
                .new_string("{\"error\":\"invalid index\"}")
                .map(|s| s.into_raw())
                .unwrap_or(std::ptr::null_mut());
        }
        consume_ptr_to_jstring(&mut env, aurora_activate(index as usize))
    }

    #[no_mangle]
    pub unsafe extern "system" fn Java_com_aurora_proxy_jni_AuroraCore_nativeDeactivate(
        mut env: JNIEnv,
        _class: JClass,
    ) -> jstring {
        let rc = aurora_deactivate();
        code_to_jstring(&mut env, rc, "aurora_deactivate failed")
    }

    #[no_mangle]
    pub unsafe extern "system" fn Java_com_aurora_proxy_jni_AuroraCore_nativeSnapshot(
        mut env: JNIEnv,
        _class: JClass,
    ) -> jstring {
        consume_ptr_to_jstring(&mut env, aurora_snapshot())
    }

    #[no_mangle]
    pub unsafe extern "system" fn Java_com_aurora_proxy_jni_AuroraCore_nativeUpdateConfig(
        mut env: JNIEnv,
        _class: JClass,
        config_json: JString,
    ) -> jstring {
        let c = jstr_to_cstring(&mut env, config_json);
        let rc = aurora_update_config(c.as_ptr());
        code_to_jstring(&mut env, rc, "aurora_update_config failed")
    }

    #[no_mangle]
    pub unsafe extern "system" fn Java_com_aurora_proxy_jni_AuroraCore_nativeSaveProfiles(
        mut env: JNIEnv,
        _class: JClass,
    ) -> jstring {
        let rc = aurora_save_profiles();
        code_to_jstring(&mut env, rc, "aurora_save_profiles failed")
    }

    #[no_mangle]
    pub unsafe extern "system" fn Java_com_aurora_proxy_jni_AuroraCore_freeString(
        _env: JNIEnv,
        _class: JClass,
        ptr: jlong,
    ) {
        if ptr != 0 {
            aurora_free_string(ptr as *mut c_char);
        }
    }

    #[no_mangle]
    pub unsafe extern "system" fn Java_com_aurora_proxy_jni_AuroraCore_nativeTrayStart(
        mut env: JNIEnv,
        _class: JClass,
        state_json: JString,
        icon_argb: JByteArray,
        width: jint,
        height: jint,
    ) -> jboolean {
        #[cfg(target_os = "linux")]
        {
            let json_str: String = env
                .get_string(&state_json)
                .map(|g| g.into())
                .unwrap_or_default();
            let bytes = if icon_argb.is_null() {
                Vec::new()
            } else {
                env.convert_byte_array(&icon_argb).unwrap_or_default()
            };
            let ok = panic::catch_unwind(|| {
                crate::linux_tray::start(&json_str, bytes, width, height)
            })
            .unwrap_or(false);
            if ok { JNI_TRUE } else { JNI_FALSE }
        }
        #[cfg(not(target_os = "linux"))]
        {
            let _ = (&mut env, state_json, icon_argb, width, height);
            JNI_FALSE
        }
    }

    #[no_mangle]
    pub unsafe extern "system" fn Java_com_aurora_proxy_jni_AuroraCore_nativeTrayUpdate(
        mut env: JNIEnv,
        _class: JClass,
        state_json: JString,
        icon_argb: JByteArray,
        width: jint,
        height: jint,
    ) -> jboolean {
        #[cfg(target_os = "linux")]
        {
            let json_str: String = env
                .get_string(&state_json)
                .map(|g| g.into())
                .unwrap_or_default();
            let bytes = if icon_argb.is_null() {
                Vec::new()
            } else {
                env.convert_byte_array(&icon_argb).unwrap_or_default()
            };
            let ok = panic::catch_unwind(|| {
                crate::linux_tray::update(&json_str, bytes, width, height)
            })
            .unwrap_or(false);
            if ok { JNI_TRUE } else { JNI_FALSE }
        }
        #[cfg(not(target_os = "linux"))]
        {
            let _ = (&mut env, state_json, icon_argb, width, height);
            JNI_FALSE
        }
    }

    #[no_mangle]
    pub unsafe extern "system" fn Java_com_aurora_proxy_jni_AuroraCore_nativeTrayPollEvent(
        env: JNIEnv,
        _class: JClass,
        timeout_ms: jint,
    ) -> jstring {
        #[cfg(target_os = "linux")]
        {
            let ev = panic::catch_unwind(|| crate::linux_tray::poll_event(timeout_ms))
                .ok()
                .flatten();
            match ev {
                Some(s) => env
                    .new_string(s)
                    .map(|js| js.into_raw())
                    .unwrap_or(std::ptr::null_mut()),
                None => std::ptr::null_mut(),
            }
        }
        #[cfg(not(target_os = "linux"))]
        {
            let _ = (env, timeout_ms);
            std::ptr::null_mut()
        }
    }

    #[no_mangle]
    pub unsafe extern "system" fn Java_com_aurora_proxy_jni_AuroraCore_nativeTrayStop(
        _env: JNIEnv,
        _class: JClass,
    ) {
        #[cfg(target_os = "linux")]
        {
            let _ = panic::catch_unwind(crate::linux_tray::stop);
        }
    }
}
