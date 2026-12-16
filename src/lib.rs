pub mod config;
pub mod engine;
pub mod profile;
pub mod subscription;

use std::sync::{Arc, Mutex};

pub struct Core {
    pub state: Arc<Mutex<CoreState>>,
}

#[derive(Debug, Default)]
pub struct CoreState {
    pub profiles: Vec<profile::Profile>,
    pub active: Option<usize>,
    pub config: config::ClientConfig,
}

impl Core {
    pub fn new() -> Self {
        Self {
            state: Arc::new(Mutex::new(CoreState::default())),
        }
    }
}

impl Default for Core {
    fn default() -> Self {
        Self::new()
    }
}