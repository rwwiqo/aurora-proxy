use ksni::blocking::{Handle, TrayMethods};
use ksni::menu::{CheckmarkItem, MenuItem, StandardItem, SubMenu};
use serde::Deserialize;
use std::collections::VecDeque;
use std::sync::{Condvar, Mutex, OnceLock};
use std::time::Duration;

#[derive(Debug, Clone, Default, Deserialize)]
pub struct TrayServerItem {
    pub index: i32,
    pub name: String,
    pub active: bool,
}

#[derive(Debug, Clone, Default, Deserialize)]
pub struct TrayMenuState {
    #[serde(default)]
    pub connected: bool,
    #[serde(default)]
    pub status_label: String,
    #[serde(default)]
    pub tooltip: String,
    #[serde(default)]
    pub tooltip_desc: String,
    #[serde(default)]
    pub connect_label: String,
    #[serde(default)]
    pub reconnect_label: String,
    #[serde(default)]
    pub disconnect_label: String,
    #[serde(default)]
    pub servers_label: String,
    #[serde(default)]
    pub servers: Vec<TrayServerItem>,
    #[serde(default)]
    pub mode_label: String,
    #[serde(default)]
    pub mode_proxy_label: String,
    #[serde(default)]
    pub mode_tun_label: String,
    #[serde(default)]
    pub mode_is_tun: bool,
    #[serde(default)]
    pub diagnostics_label: String,
    #[serde(default)]
    pub toggle_window_label: String,
    #[serde(default)]
    pub quit_label: String,
}

#[derive(Debug)]
struct AuroraLinuxTray {
    state: TrayMenuState,
    icon: Option<ksni::Icon>,
}

static TRAY_HANDLE: OnceLock<Mutex<Option<Handle<AuroraLinuxTray>>>> = OnceLock::new();
static EVENT_QUEUE: OnceLock<(Mutex<VecDeque<String>>, Condvar)> = OnceLock::new();

fn handle_slot() -> &'static Mutex<Option<Handle<AuroraLinuxTray>>> {
    TRAY_HANDLE.get_or_init(|| Mutex::new(None))
}

fn event_queue() -> &'static (Mutex<VecDeque<String>>, Condvar) {
    EVENT_QUEUE.get_or_init(|| (Mutex::new(VecDeque::new()), Condvar::new()))
}

fn push_event(json: String) {
    let (lock, cvar) = event_queue();
    let mut q = lock.lock().unwrap_or_else(|e| e.into_inner());
    if q.len() >= 64 {
        q.pop_front();
    }
    q.push_back(json);
    cvar.notify_one();
}

impl ksni::Tray for AuroraLinuxTray {
    fn id(&self) -> String {
        "aurora-proxy".into()
    }

    fn category(&self) -> ksni::Category {
        ksni::Category::ApplicationStatus
    }

    fn title(&self) -> String {
        if self.state.tooltip.is_empty() {
            "Aurora Proxy".into()
        } else {
            self.state.tooltip.clone()
        }
    }

    fn icon_name(&self) -> String {
        "aurora-proxy".into()
    }

    fn icon_pixmap(&self) -> Vec<ksni::Icon> {
        match &self.icon {
            Some(ic) => vec![ic.clone()],
            None => Vec::new(),
        }
    }

    fn tool_tip(&self) -> ksni::ToolTip {
        ksni::ToolTip {
            title: self.title(),
            description: self.state.tooltip_desc.clone(),
            ..Default::default()
        }
    }

    fn activate(&mut self, _x: i32, _y: i32) {
        push_event(r#"{"type":"toggle_window"}"#.to_string());
    }

    fn secondary_activate(&mut self, _x: i32, _y: i32) {
        push_event(r#"{"type":"toggle_vpn"}"#.to_string());
    }

    fn menu(&self) -> Vec<MenuItem<Self>> {
        let mut items: Vec<MenuItem<Self>> = Vec::new();

        if !self.state.status_label.is_empty() {
            items.push(
                StandardItem {
                    label: self.state.status_label.clone(),
                    enabled: false,
                    ..Default::default()
                }
                .into(),
            );
            items.push(MenuItem::Separator);
        }

        if self.state.connected {
            items.push(
                StandardItem {
                    label: self.state.reconnect_label.clone(),
                    icon_name: "view-refresh-symbolic".into(),
                    activate: Box::new(|_| {
                        push_event(r#"{"type":"reconnect"}"#.to_string());
                    }),
                    ..Default::default()
                }
                .into(),
            );
            items.push(
                StandardItem {
                    label: self.state.disconnect_label.clone(),
                    icon_name: "network-offline-symbolic".into(),
                    activate: Box::new(|_| {
                        push_event(r#"{"type":"disconnect"}"#.to_string());
                    }),
                    ..Default::default()
                }
                .into(),
            );
        } else {
            items.push(
                StandardItem {
                    label: self.state.connect_label.clone(),
                    icon_name: "network-vpn-symbolic".into(),
                    activate: Box::new(|_| {
                        push_event(r#"{"type":"connect"}"#.to_string());
                    }),
                    ..Default::default()
                }
                .into(),
            );
        }

        if !self.state.servers.is_empty() {
            let server_items: Vec<MenuItem<Self>> = self
                .state
                .servers
                .iter()
                .map(|srv| {
                    let idx = srv.index;
                    CheckmarkItem {
                        label: srv.name.clone(),
                        checked: srv.active,
                        activate: Box::new(move |_| {
                            push_event(format!(r#"{{"type":"select_server","index":{idx}}}"#));
                        }),
                        ..Default::default()
                    }
                    .into()
                })
                .collect();

            items.push(
                SubMenu {
                    label: self.state.servers_label.clone(),
                    icon_name: "network-server-symbolic".into(),
                    submenu: server_items,
                    ..Default::default()
                }
                .into(),
            );
        }

        items.push(
            SubMenu {
                label: self.state.mode_label.clone(),
                icon_name: "preferences-system-network-symbolic".into(),
                submenu: vec![
                    CheckmarkItem {
                        label: self.state.mode_proxy_label.clone(),
                        checked: !self.state.mode_is_tun,
                        activate: Box::new(|_| {
                            push_event(r#"{"type":"set_mode","mode":"proxy"}"#.to_string());
                        }),
                        ..Default::default()
                    }
                    .into(),
                    CheckmarkItem {
                        label: self.state.mode_tun_label.clone(),
                        checked: self.state.mode_is_tun,
                        activate: Box::new(|_| {
                            push_event(r#"{"type":"set_mode","mode":"tun"}"#.to_string());
                        }),
                        ..Default::default()
                    }
                    .into(),
                ],
                ..Default::default()
            }
            .into(),
        );

        items.push(
            StandardItem {
                label: self.state.diagnostics_label.clone(),
                icon_name: "utilities-system-monitor-symbolic".into(),
                activate: Box::new(|_| {
                    push_event(r#"{"type":"diagnostics"}"#.to_string());
                }),
                ..Default::default()
            }
            .into(),
        );

        items.push(MenuItem::Separator);

        items.push(
            StandardItem {
                label: self.state.toggle_window_label.clone(),
                icon_name: "window-new-symbolic".into(),
                activate: Box::new(|_| {
                    push_event(r#"{"type":"toggle_window"}"#.to_string());
                }),
                ..Default::default()
            }
            .into(),
        );

        items.push(
            StandardItem {
                label: self.state.quit_label.clone(),
                icon_name: "application-exit-symbolic".into(),
                activate: Box::new(|_| {
                    push_event(r#"{"type":"quit"}"#.to_string());
                }),
                ..Default::default()
            }
            .into(),
        );

        items
    }
}

fn build_icon(argb: Vec<u8>, width: i32, height: i32) -> Option<ksni::Icon> {
    if width <= 0 || height <= 0 {
        return None;
    }
    let expected = (width as usize).checked_mul(height as usize)?.checked_mul(4)?;
    if argb.len() != expected {
        return None;
    }
    Some(ksni::Icon {
        width,
        height,
        data: argb,
    })
}

pub fn start(state_json: &str, icon_argb: Vec<u8>, width: i32, height: i32) -> bool {
    let state: TrayMenuState = match serde_json::from_str(state_json) {
        Ok(s) => s,
        Err(_) => return false,
    };
    let icon = build_icon(icon_argb, width, height);

    let mut slot = handle_slot().lock().unwrap_or_else(|e| e.into_inner());
    if let Some(existing) = slot.as_ref() {
        existing.update(move |tray| {
            tray.state = state;
            if icon.is_some() {
                tray.icon = icon;
            }
        });
        return true;
    }

    let tray = AuroraLinuxTray { state, icon };
    match tray.spawn() {
        Ok(handle) => {
            *slot = Some(handle);
            true
        }
        Err(_) => false,
    }
}

pub fn update(state_json: &str, icon_argb: Vec<u8>, width: i32, height: i32) -> bool {
    let state: TrayMenuState = match serde_json::from_str(state_json) {
        Ok(s) => s,
        Err(_) => return false,
    };
    let icon = build_icon(icon_argb, width, height);
    let slot = handle_slot().lock().unwrap_or_else(|e| e.into_inner());
    if let Some(handle) = slot.as_ref() {
        handle.update(move |tray| {
            tray.state = state;
            if icon.is_some() {
                tray.icon = icon;
            }
        });
        true
    } else {
        false
    }
}

pub fn poll_event(timeout_ms: i32) -> Option<String> {
    let (lock, cvar) = event_queue();
    let mut q = lock.lock().unwrap_or_else(|e| e.into_inner());
    if let Some(ev) = q.pop_front() {
        return Some(ev);
    }
    let ms = timeout_ms.clamp(10, 10_000) as u64;
    let (mut q2, _) = cvar
        .wait_timeout(q, Duration::from_millis(ms))
        .unwrap_or_else(|e| e.into_inner());
    q2.pop_front()
}

pub fn stop() {
    let mut slot = handle_slot().lock().unwrap_or_else(|e| e.into_inner());
    if let Some(handle) = slot.take() {
        let _ = handle.shutdown();
    }
    let (_, cvar) = event_queue();
    cvar.notify_all();
}
