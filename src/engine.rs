use crate::config::{ClientConfig, ConfigStore};
use crate::profile::{Profile, ProfileStore, StoreError};
use crate::subscription::{parse_subscription, ImportResult};
use crate::{Core, CoreState};
use std::sync::MutexGuard;

impl Core {
    fn lock_state(&self) -> MutexGuard<'_, CoreState> {
        self.state.lock().unwrap_or_else(|e| e.into_inner())
    }

    pub fn import(&self, text: &str) -> ImportResult {
        let parsed = parse_subscription(text);
        if !parsed.profiles.is_empty() {
            let mut state = self.lock_state();
            for profile in parsed.profiles.clone() {
                if !state.profiles.iter().any(|p| p.source == profile.source) {
                    state.profiles.push(profile);
                }
            }
        }
        parsed
    }

    pub fn add_profile(&self, profile: Profile) -> usize {
        let mut state = self.lock_state();
        state.profiles.push(profile);
        state.profiles.len() - 1
    }

    pub fn remove_profile(&self, index: usize) -> bool {
        let mut state = self.lock_state();
        if index >= state.profiles.len() {
            return false;
        }
        state.profiles.remove(index);
        state.active = match state.active {
            Some(a) if a == index => None,
            Some(a) if a > index => Some(a - 1),
            other => other,
        };
        true
    }

    pub fn activate(&self, index: usize) -> Result<(), String> {
        let mut state = self.lock_state();
        if index >= state.profiles.len() {
            return Err("профиль не найден".into());
        }
        state.active = Some(index);
        Ok(())
    }

    pub fn deactivate(&self) {
        let mut state = self.lock_state();
        state.active = None;
    }

    pub fn snapshot(&self) -> CoreSnapshot {
        let state = self.lock_state();
        CoreSnapshot {
            profiles: state.profiles.clone(),
            active: state.active,
            config: state.config.clone(),
        }
    }

    pub fn update_config(&self, config: ClientConfig) {
        let mut state = self.lock_state();
        state.config = config;
    }

    pub fn load_profiles(&self, store: &ProfileStore) -> Result<usize, StoreError> {
        let loaded = store.load()?;
        let mut state = self.lock_state();
        let mut added = 0;
        for profile in loaded {
            if !state.profiles.iter().any(|p| p.source == profile.source) {
                state.profiles.push(profile);
                added += 1;
            }
        }
        Ok(added)
    }

    pub fn save_profiles(&self, store: &ProfileStore) -> Result<(), StoreError> {
        let state = self.lock_state();
        store.save(&state.profiles)
    }

    pub fn load_config(&self, store: &ConfigStore) -> Result<(), StoreError> {
        let cfg = store.load()?;
        let mut state = self.lock_state();
        state.config = cfg;
        Ok(())
    }

    pub fn save_config(&self, store: &ConfigStore) -> Result<(), StoreError> {
        let state = self.lock_state();
        store.save(&state.config)
    }
}

#[derive(Debug, Clone)]
pub struct CoreSnapshot {
    pub profiles: Vec<Profile>,
    pub active: Option<usize>,
    pub config: ClientConfig,
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn remove_profile_updates_active_index_correctly() {
        let core = Core::new();
        core.import(
            "vless://a@1.1.1.1:443#A\nvless://b@2.2.2.2:443#B\nvless://c@3.3.3.3:443#C",
        );
        core.activate(2).unwrap();

        assert!(core.remove_profile(0));
        assert_eq!(core.snapshot().active, Some(1));
        assert_eq!(core.snapshot().profiles[1].name, "C");

        assert!(core.remove_profile(1));
        assert_eq!(core.snapshot().active, None);

        assert!(!core.remove_profile(99));
    }

    #[test]
    fn import_deduplicates_by_source() {
        let core = Core::new();
        core.import("vless://a@1.1.1.1:443#A");
        core.import("vless://a@1.1.1.1:443#A");
        assert_eq!(core.snapshot().profiles.len(), 1);
    }

    #[test]
    fn stores_roundtrip_profiles_and_config() {
        let dir = std::env::temp_dir().join(format!("aurora_test_{}", std::process::id()));
        let profile_store = ProfileStore::new(dir.join("profiles.json"));
        let config_store = ConfigStore::new(dir.join("config.json"));

        let core = Core::new();
        core.import("vless://a@1.1.1.1:443#Saved");
        let mut cfg = ClientConfig {
            liquid_glass: false,
            ..ClientConfig::default()
        };
        cfg.ambient.density = 120;
        core.update_config(cfg);

        core.save_profiles(&profile_store).unwrap();
        core.save_config(&config_store).unwrap();

        let restored = Core::new();
        assert_eq!(restored.load_profiles(&profile_store).unwrap(), 1);
        restored.load_config(&config_store).unwrap();

        let snap = restored.snapshot();
        assert_eq!(snap.profiles.len(), 1);
        assert_eq!(snap.profiles[0].name, "Saved");
        assert!(!snap.config.liquid_glass);
        assert_eq!(snap.config.ambient.density, 120);

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn activate_out_of_bounds_and_deactivate() {
        let core = Core::new();
        assert!(core.activate(0).is_err());
        core.import("vless://a@1.1.1.1:443#Only");
        assert!(core.activate(1).is_err());
        assert!(core.activate(0).is_ok());
        assert_eq!(core.snapshot().active, Some(0));
        core.deactivate();
        assert_eq!(core.snapshot().active, None);
    }

    #[test]
    fn remove_profile_before_and_after_active_index() {
        let core = Core::new();
        core.import(
            "vless://a@1.1.1.1:443#A\nvless://b@2.2.2.2:443#B\nvless://c@3.3.3.3:443#C\nvless://d@4.4.4.4:443#D",
        );
        core.activate(1).unwrap();

        // Removing after active leaves active unchanged
        assert!(core.remove_profile(3));
        assert_eq!(core.snapshot().active, Some(1));
        assert_eq!(core.snapshot().profiles[1].name, "B");

        // Removing before active shifts active down by 1
        assert!(core.remove_profile(0));
        assert_eq!(core.snapshot().active, Some(0));
        assert_eq!(core.snapshot().profiles[0].name, "B");
    }

    #[test]
    fn concurrent_atomic_saves_never_corrupt_files() {
        use std::sync::Arc;
        let dir = std::env::temp_dir().join(format!("aurora_concurrent_{}", std::process::id()));
        let core = Arc::new(Core::new());
        core.import("vless://a@1.1.1.1:443#A\ntrojan://b@2.2.2.2:443#B");

        let mut handles = Vec::new();
        for i in 0..8 {
            let core_c = Arc::clone(&core);
            let dir_c = dir.clone();
            handles.push(std::thread::spawn(move || {
                let ps = ProfileStore::new(dir_c.join("profiles.json"));
                let cs = ConfigStore::new(dir_c.join("config.json"));
                for _ in 0..5 {
                    let _ = core_c.save_profiles(&ps);
                    let mut cfg = ClientConfig::default();
                    cfg.ambient.density = 50 + i;
                    core_c.update_config(cfg);
                    let _ = core_c.save_config(&cs);
                }
            }));
        }
        for h in handles {
            h.join().unwrap();
        }

        let ps = ProfileStore::new(dir.join("profiles.json"));
        let cs = ConfigStore::new(dir.join("config.json"));
        let loaded_profiles = ps.load().unwrap();
        let loaded_cfg = cs.load().unwrap();
        assert_eq!(loaded_profiles.len(), 2);
        assert!(loaded_cfg.ambient.density >= 50);

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn missing_store_files_return_defaults() {
        let dir = std::env::temp_dir().join(format!("aurora_missing_{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        let ps = ProfileStore::new(dir.join("none_profiles.json"));
        let cs = ConfigStore::new(dir.join("none_config.json"));
        assert!(ps.load().unwrap().is_empty());
        assert_eq!(cs.load().unwrap().theme_id, "cobalt");
    }
}