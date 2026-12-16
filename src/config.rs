use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ThemePalette {
    pub name: String,
    pub accent: [u8; 3],
    pub background: [u8; 3],
    pub surface: [u8; 3],
    pub text_primary: [u8; 3],
    pub text_secondary: [u8; 3],
}

impl Default for ThemePalette {
    fn default() -> Self {
        Self {
            name: "cobalt".into(),
            accent: [0x7E, 0xB2, 0xFF],
            background: [0x06, 0x10, 0x20],
            surface: [0x13, 0x27, 0x47],
            text_primary: [0xF2, 0xF7, 0xFF],
            text_secondary: [0xA0, 0xB8, 0xD8],
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Theme {
    pub id: String,
    pub palette: ThemePalette,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AmbientConfig {
    pub enabled: bool,
    pub particle_type: String,
    pub density: u32,
}

impl Default for AmbientConfig {
    fn default() -> Self {
        Self {
            enabled: true,
            particle_type: "snow".into(),
            density: 60,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ClientConfig {
    pub theme_id: String,
    pub themes: Vec<Theme>,
    pub ambient: AmbientConfig,
    pub liquid_glass: bool,
    pub rainbow_border: bool,
}

impl Default for ClientConfig {
    fn default() -> Self {
        Self {
            theme_id: "cobalt".into(),
            themes: vec![Theme {
                id: "cobalt".into(),
                palette: ThemePalette::default(),
            }],
            ambient: AmbientConfig::default(),
            liquid_glass: true,
            rainbow_border: true,
        }
    }
}

impl ClientConfig {
    pub fn find_theme(&self, id: &str) -> Option<&Theme> {
        self.themes.iter().find(|t| t.id == id)
    }
}

pub struct ConfigStore {
    path: std::path::PathBuf,
}

impl ConfigStore {
    pub fn new(path: impl Into<std::path::PathBuf>) -> Self {
        Self { path: path.into() }
    }

    pub fn load(&self) -> Result<ClientConfig, crate::profile::StoreError> {
        if !self.path.exists() {
            return Ok(ClientConfig::default());
        }
        let raw = std::fs::read_to_string(&self.path)?;
        serde_json::from_str(&raw).map_err(crate::profile::StoreError::Parse)
    }

    pub fn save(&self, config: &ClientConfig) -> Result<(), crate::profile::StoreError> {
        let raw =
            serde_json::to_string_pretty(config).map_err(crate::profile::StoreError::Serialize)?;
        crate::profile::write_atomic(&self.path, &raw)?;
        Ok(())
    }

    pub fn path(&self) -> &std::path::Path {
        &self.path
    }
}