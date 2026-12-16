use crate::profile::{generate_id, Profile, Protocol};
use base64::engine::general_purpose::{
    STANDARD as B64, STANDARD_NO_PAD as B64_NO_PAD, URL_SAFE as B64_URL,
    URL_SAFE_NO_PAD as B64_URL_NO_PAD,
};
use base64::Engine;
use urlencoding::decode;

#[derive(Debug)]
pub struct LinkError {
    pub input: String,
    pub reason: String,
}

#[derive(Debug, Default)]
pub struct ImportResult {
    pub profiles: Vec<Profile>,
    pub errors: Vec<LinkError>,
}

pub fn parse_subscription(text: &str) -> ImportResult {
    let mut result = ImportResult::default();
    let trimmed = text.trim().trim_start_matches('\u{FEFF}');

    if !trimmed.contains("://") {
        if let Some(decoded) = try_base64(trimmed) {
            for line in decoded.trim_start_matches('\u{FEFF}').lines() {
                add_link(&mut result, line);
            }
            return result;
        }
    }

    for line in trimmed.lines() {
        add_link(&mut result, line);
    }
    result
}

fn decode_base64_any(text: &str) -> Option<Vec<u8>> {
    let cleaned: String = text.chars().filter(|c| !c.is_whitespace()).collect();
    if cleaned.is_empty() {
        return None;
    }
    B64.decode(&cleaned)
        .or_else(|_| B64_NO_PAD.decode(&cleaned))
        .or_else(|_| B64_URL.decode(&cleaned))
        .or_else(|_| B64_URL_NO_PAD.decode(&cleaned))
        .ok()
}

fn try_base64(text: &str) -> Option<String> {
    let cleaned: String = text.chars().filter(|c| !c.is_whitespace()).collect();
    if cleaned.len() < 8
        || !cleaned
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || "+-_/=".contains(c))
    {
        return None;
    }
    let bytes = decode_base64_any(&cleaned)?;
    let decoded = String::from_utf8(bytes).ok()?;
    if decoded.contains("://") {
        Some(decoded)
    } else {
        None
    }
}

fn add_link(result: &mut ImportResult, line: &str) {
    let line = line.trim().trim_start_matches('\u{FEFF}');
    if line.is_empty() || line.starts_with('#') || line.starts_with("//") {
        return;
    }
    match parse_link(line) {
        Ok(profile) => result.profiles.push(profile),
        Err(reason) => result.errors.push(LinkError {
            input: line.to_string(),
            reason,
        }),
    }
}

pub fn parse_link(link: &str) -> Result<Profile, String> {
    let link = link.trim().trim_start_matches('\u{FEFF}');
    let (scheme, rest) = link.split_once("://").ok_or("нет схемы ://")?;
    let protocol =
        Protocol::parse(scheme).ok_or_else(|| format!("неизвестный протокол: {scheme}"))?;

    if protocol == Protocol::Vmess && !rest.contains('@') {
        if let Ok(profile) = parse_vmess_json_link(link, rest) {
            return Ok(profile);
        }
    }

    let (before_hash, name) = match rest.split_once('#') {
        Some((b, n)) => (
            b,
            decode(n)
                .map(|s| s.trim().to_string())
                .ok()
                .filter(|s| !s.is_empty()),
        ),
        None => (rest, None),
    };

    let (authority_with_path, query) = match before_hash.split_once('?') {
        Some((a, q)) => (a, Some(q)),
        None => (before_hash, None),
    };

    let (userinfo, raw_hostport) = if protocol == Protocol::Shadowsocks
        && !authority_with_path.contains('@')
    {
        let b64_part = authority_with_path.split('/').next().unwrap_or(authority_with_path);
        if let Some(decoded) = decode_base64_any(b64_part).and_then(|b| String::from_utf8(b).ok()) {
            if let Some((ui, hp)) = decoded.rsplit_once('@') {
                return build_ss_profile_from_parts(link, name, ui, hp, query);
            }
        }
        (None, authority_with_path)
    } else {
        authority_with_path
            .rsplit_once('@')
            .map(|(u, h)| (Some(u), h))
            .unwrap_or((None, authority_with_path))
    };

    let hostport = strip_authority_path(raw_hostport);
    let (host, parsed_port, mport) = split_host_and_port(hostport, protocol, query)?;

    if host.is_empty() {
        return Err("пустой хост".into());
    }

    let mut params = serde_json::Map::new();
    if let Some(q) = query {
        for pair in q.split('&') {
            if pair.is_empty() {
                continue;
            }
            if let Some((k, v)) = pair.split_once('=') {
                params.insert(k.to_string(), serde_json::Value::String(v.to_string()));
            }
        }
    }
    if let Some(mp) = mport {
        params
            .entry("mport".to_string())
            .or_insert_with(|| serde_json::Value::String(mp));
    }

    if protocol == Protocol::Shadowsocks {
        if let Some(ui) = userinfo {
            populate_ss_userinfo(&mut params, ui);
        }
    }

    Ok(Profile {
        id: generate_id(),
        name: name.unwrap_or_else(|| format!("{} {}", protocol.as_str().to_uppercase(), host)),
        protocol,
        host,
        port: parsed_port,
        params: serde_json::Value::Object(params),
        source: link.to_string(),
    })
}

fn build_ss_profile_from_parts(
    source_link: &str,
    name: Option<String>,
    userinfo: &str,
    raw_hostport: &str,
    query: Option<&str>,
) -> Result<Profile, String> {
    let hostport = strip_authority_path(raw_hostport);
    let (host, port, _) = split_host_and_port(hostport, Protocol::Shadowsocks, query)?;
    if host.is_empty() {
        return Err("пустой хост".into());
    }

    let mut params = serde_json::Map::new();
    if let Some(q) = query {
        for pair in q.split('&') {
            if let Some((k, v)) = pair.split_once('=') {
                params.insert(k.to_string(), serde_json::Value::String(v.to_string()));
            }
        }
    }
    populate_ss_userinfo(&mut params, userinfo);

    Ok(Profile {
        id: generate_id(),
        name: name.unwrap_or_else(|| format!("SS {}", host)),
        protocol: Protocol::Shadowsocks,
        host,
        port,
        params: serde_json::Value::Object(params),
        source: source_link.to_string(),
    })
}

fn populate_ss_userinfo(params: &mut serde_json::Map<String, serde_json::Value>, ui: &str) {
    let trimmed = ui.trim_start_matches("ss://");
    if let Some((method, password)) = trimmed.split_once(':') {
        params.insert("method".into(), serde_json::json!(method));
        params.insert("password".into(), serde_json::json!(password));
        return;
    }
    if let Some(decoded) = decode_base64_any(trimmed).and_then(|b| String::from_utf8(b).ok()) {
        if let Some((method, password)) = decoded.split_once(':') {
            params.insert("method".into(), serde_json::json!(method));
            params.insert("password".into(), serde_json::json!(password));
        }
    }
}

fn parse_vmess_json_link(source_link: &str, rest: &str) -> Result<Profile, String> {
    let (b64_part, hash_name) = match rest.split_once('#') {
        Some((b, n)) => (
            b,
            decode(n)
                .map(|s| s.trim().to_string())
                .ok()
                .filter(|s| !s.is_empty()),
        ),
        None => (rest, None),
    };
    let bytes = decode_base64_any(b64_part).ok_or("некорректный base64 vmess")?;
    let json_str = String::from_utf8(bytes).map_err(|_| "некорректный utf8 vmess")?;
    let v: serde_json::Value =
        serde_json::from_str(&json_str).map_err(|_| "некорректный JSON vmess")?;

    let host = v
        .get("add")
        .and_then(|x| x.as_str())
        .unwrap_or("")
        .trim()
        .to_string();
    if host.is_empty() {
        return Err("пустой хост в vmess".into());
    }

    let port: u16 = match v.get("port") {
        Some(serde_json::Value::Number(n)) => n.as_u64().and_then(|p| u16::try_from(p).ok()),
        Some(serde_json::Value::String(s)) => s.trim().parse::<u16>().ok(),
        _ => None,
    }
    .unwrap_or(443);

    let ps_name = v
        .get("ps")
        .and_then(|x| x.as_str())
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty());

    let mut params = serde_json::Map::new();
    let copy_str = |params: &mut serde_json::Map<String, serde_json::Value>,
                    src_key: &str,
                    dst_key: &str| {
        if let Some(val) = v.get(src_key) {
            if let Some(s) = val.as_str() {
                if !s.is_empty() {
                    params.insert(dst_key.to_string(), serde_json::Value::String(s.to_string()));
                }
            } else if val.is_number() {
                params.insert(dst_key.to_string(), serde_json::Value::String(val.to_string()));
            }
        }
    };
    copy_str(&mut params, "id", "uuid");
    copy_str(&mut params, "aid", "alterId");
    copy_str(&mut params, "scy", "security_method");
    copy_str(&mut params, "net", "type");
    copy_str(&mut params, "host", "host");
    copy_str(&mut params, "path", "path");
    copy_str(&mut params, "sni", "sni");
    copy_str(&mut params, "fp", "fp");
    copy_str(&mut params, "alpn", "alpn");
    copy_str(&mut params, "type", "headerType");
    if let Some(tls) = v.get("tls").and_then(|x| x.as_str()) {
        if !tls.is_empty() {
            params.insert("security".to_string(), serde_json::Value::String(tls.to_string()));
        }
    }

    Ok(Profile {
        id: generate_id(),
        name: hash_name
            .or(ps_name)
            .unwrap_or_else(|| format!("VMESS {}", host)),
        protocol: Protocol::Vmess,
        host,
        port,
        params: serde_json::Value::Object(params),
        source: source_link.to_string(),
    })
}

fn strip_authority_path(raw_hostport: &str) -> &str {
    if let Some(bracket_end) = raw_hostport.find(']') {
        let after_bracket = &raw_hostport[bracket_end + 1..];
        if let Some(slash) = after_bracket.find('/') {
            return &raw_hostport[..bracket_end + 1 + slash];
        }
        return raw_hostport;
    }
    match raw_hostport.find('/') {
        Some(idx) => &raw_hostport[..idx],
        None => raw_hostport,
    }
}

fn default_port_for(protocol: Protocol) -> Option<u16> {
    match protocol {
        Protocol::Vless
        | Protocol::Vmess
        | Protocol::Trojan
        | Protocol::Hysteria2
        | Protocol::Hysteria
        | Protocol::Tuic
        | Protocol::AnyTls => Some(443),
        Protocol::WireGuard => Some(51820),
        Protocol::Socks5 => Some(1080),
        Protocol::Shadowsocks => None,
    }
}

fn split_host_and_port(
    hostport: &str,
    protocol: Protocol,
    query: Option<&str>,
) -> Result<(String, u16, Option<String>), String> {
    let query_port = query.and_then(|q| {
        q.split('&').find_map(|pair| {
            pair.strip_prefix("port=")
                .and_then(|v| v.parse::<u16>().ok())
        })
    });

    if let Some(rest_after_open) = hostport.strip_prefix('[') {
        if let Some((ipv6_host, after_close)) = rest_after_open.split_once(']') {
            if after_close.is_empty() {
                let port = query_port
                    .or_else(|| default_port_for(protocol))
                    .ok_or("нет :порт")?;
                return Ok((ipv6_host.to_string(), port, None));
            }
            if let Some(port_part) = after_close.strip_prefix(':') {
                let (p, mport) = parse_port_or_range(port_part)?;
                return Ok((ipv6_host.to_string(), p, mport));
            }
            return Err("некорректный IPv6 хост:порт".into());
        }
    }

    if let Some((h, p_raw)) = hostport.rsplit_once(':') {
        if !p_raw.is_empty() {
            if let Ok((p, mport)) = parse_port_or_range(p_raw) {
                return Ok((h.to_string(), p, mport));
            }
        }
    }

    let port = query_port
        .or_else(|| default_port_for(protocol))
        .ok_or("нет :порт")?;
    Ok((hostport.to_string(), port, None))
}

fn parse_port_or_range(raw: &str) -> Result<(u16, Option<String>), String> {
    if let Ok(p) = raw.parse::<u16>() {
        return Ok((p, None));
    }
    let first_token = raw.split(',').next().unwrap_or(raw).trim();
    let first_port_str = first_token.split('-').next().unwrap_or(first_token).trim();
    if let Ok(p) = first_port_str.parse::<u16>() {
        if raw
            .chars()
            .all(|c| c.is_ascii_digit() || c == ',' || c == '-')
        {
            return Ok((p, Some(raw.to_string())));
        }
    }
    Err("некорректный порт".into())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_vless_link() {
        let p = parse_link(
            "vless://1234abcd-5678@1.2.3.4:443?security=reality&sni=example.com&type=tcp#My%20Server",
        )
        .unwrap();
        assert_eq!(p.protocol, Protocol::Vless);
        assert_eq!(p.host, "1.2.3.4");
        assert_eq!(p.port, 443);
        assert_eq!(p.name, "My Server");
    }

    #[test]
    fn parses_vless_with_path_and_xhttp() {
        let p = parse_link(
            "vless://uuid-1@example.com:443/xhttp-path?type=xhttp&security=tls#XHTTP%20Node",
        )
        .unwrap();
        assert_eq!(p.protocol, Protocol::Vless);
        assert_eq!(p.host, "example.com");
        assert_eq!(p.port, 443);
        assert_eq!(p.name, "XHTTP Node");
    }

    #[test]
    fn parses_legacy_ss_and_urlsafe_base64() {
        let creds = B64_URL_NO_PAD.encode("aes-256-gcm:pass+123@9.9.9.9:8388");
        let link = format!("ss://{creds}#Legacy%20SS");
        let p = parse_link(&link).unwrap();
        assert_eq!(p.protocol, Protocol::Shadowsocks);
        assert_eq!(p.host, "9.9.9.9");
        assert_eq!(p.port, 8388);
        assert_eq!(p.params["method"], "aes-256-gcm");
        assert_eq!(p.params["password"], "pass+123");
    }

    #[test]
    fn parses_hy2_port_hopping_and_ipv6() {
        let p = parse_link("hy2://secret@[2001:db8::1]:443,10000-20000?sni=a.com#HY2").unwrap();
        assert_eq!(p.protocol, Protocol::Hysteria2);
        assert_eq!(p.host, "2001:db8::1");
        assert_eq!(p.port, 443);
        assert_eq!(p.params["mport"], "443,10000-20000");
    }

    #[test]
    fn parses_vmess_base64_json() {
        let payload = B64.encode(
            r#"{"v":"2","ps":"VMess Node","add":"vm.example.com","port":"443","id":"1111-2222","aid":"0","net":"ws","host":"ws.example.com","path":"/ws","tls":"tls"}"#,
        );
        let p = parse_link(&format!("vmess://{payload}")).unwrap();
        assert_eq!(p.protocol, Protocol::Vmess);
        assert_eq!(p.host, "vm.example.com");
        assert_eq!(p.port, 443);
        assert_eq!(p.name, "VMess Node");
        assert_eq!(p.params["uuid"], "1111-2222");
    }

    #[test]
    fn parses_base64_feed_with_bom_and_unpadded() {
        let raw = "\u{FEFF}vless://a@10.0.0.1:80\ntuic://u:p@10.0.0.2:443?congestion_control=bbr";
        let feed = B64_URL_NO_PAD.encode(raw);
        let res = parse_subscription(&feed);
        assert_eq!(res.profiles.len(), 2);
        assert_eq!(res.profiles[1].protocol, Protocol::Tuic);
    }

    #[test]
    fn broken_link_does_not_kill_import() {
        let res = parse_subscription("vless://ok@1.1.1.1:443\nсломанная строка");
        assert_eq!(res.profiles.len(), 1);
        assert_eq!(res.errors.len(), 1);
    }
}
