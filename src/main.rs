use aurora_core::Core;

fn main() {
    let core = Core::new();

    let demo = "vless://demo-uuid@198.51.100.1:443?security=reality&sni=sni.example.com&type=tcp#Демо-сервер\nбитая строка";
    let result = core.import(demo);

    println!("Aurora Proxy core v{}", env!("CARGO_PKG_VERSION"));
    println!("Импортировано профилей: {}", result.profiles.len());
    for p in &result.profiles {
        println!("  + {} ({}:{} {:?})", p.name, p.host, p.port, p.protocol);
    }
    println!("Ошибок парсинга: {}", result.errors.len());

    if core.activate(0).is_ok() {
        let snap = core.snapshot();
        println!("Активный профиль: {:?}", snap.profiles[snap.active.unwrap()].name);
        println!("Тема: {} | ambient: {} ({})",
            snap.config.theme_id,
            snap.config.ambient.enabled,
            snap.config.ambient.particle_type);
    }

    let store = aurora_core::profile::ProfileStore::new("profiles.json");
    core.save_profiles(&store).unwrap();
    println!("Профили сохранены в {}", store.path().display());
}