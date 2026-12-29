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
        return parse_vmess_json_link(link, rest);
    }

    let (before_hash, name) = match rest.split_once('#') {
        Some((b, n)) => {
            let decoded_name = decode(n)
                .map(|s| s.trim().to_string())
                .unwrap_or_else(|_| n.trim().to_string());
            (b, Some(decoded_name).filter(|s| !s.is_empty()))
        }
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

    let host = host.trim().to_string();
    if host.is_empty() || host.chars().any(|c| c.is_whitespace() || c.is_control()) {
        return Err("некорректный или пустой хост".into());
    }
    if parsed_port == 0 {
        return Err("порт не может быть 0".into());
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
    let host = host.trim().to_string();
    if host.is_empty() || host.chars().any(|c| c.is_whitespace() || c.is_control()) {
        return Err("некорректный или пустой хост".into());
    }
    if port == 0 {
        return Err("порт не может быть 0".into());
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
    let raw = ui.trim_start_matches("ss://");
    let decoded_url = decode(raw).map(|c| c.into_owned()).unwrap_or_else(|_| raw.to_string());
    let candidates = [raw, decoded_url.as_str()];

    for candidate in candidates {
        if let Some((method, password)) = candidate.split_once(':') {
            if !method.is_empty() {
                params.insert("method".into(), serde_json::json!(method));
                params.insert("password".into(), serde_json::json!(password));
                return;
            }
        }
    }
    for candidate in candidates {
        if let Some(decoded) = decode_base64_any(candidate).and_then(|b| String::from_utf8(b).ok()) {
            if let Some((method, password)) = decoded.split_once(':') {
                if !method.is_empty() {
                    params.insert("method".into(), serde_json::json!(method));
                    params.insert("password".into(), serde_json::json!(password));
                    return;
                }
            }
        }
    }
}

fn parse_vmess_json_link(source_link: &str, rest: &str) -> Result<Profile, String> {
    let (b64_part, hash_name) = match rest.split_once('#') {
        Some((b, n)) => {
            let decoded_name = decode(n)
                .map(|s| s.trim().to_string())
                .unwrap_or_else(|_| n.trim().to_string());
            (b, Some(decoded_name).filter(|s| !s.is_empty()))
        }
        None => (rest, None),
    };
    let bytes = decode_base64_any(b64_part).ok_or("некорректный base64 vmess")?;
    let json_str = String::from_utf8(bytes).map_err(|_| "некорректный utf8 vmess")?;
    let v: serde_json::Value =
        serde_json::from_str(json_str.trim().trim_start_matches('\u{FEFF}'))
            .map_err(|_| "некорректный JSON vmess")?;

    let raw_host = v
        .get("add")
        .and_then(|x| x.as_str())
        .unwrap_or("")
        .trim();
    let host = raw_host
        .strip_prefix('[')
        .and_then(|s| s.strip_suffix(']'))
        .unwrap_or(raw_host)
        .trim()
        .to_string();
    if host.is_empty() || host.chars().any(|c| c.is_whitespace() || c.is_control()) {
        return Err("пустой хост в vmess".into());
    }

    let port: u16 = match v.get("port") {
        Some(serde_json::Value::Number(n)) => n
            .as_u64()
            .and_then(|p| u16::try_from(p).ok())
            .filter(|&p| p > 0),
        Some(serde_json::Value::String(s)) => {
            s.trim().parse::<u16>().ok().filter(|&p| p > 0)
        }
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
    match v.get("tls") {
        Some(serde_json::Value::String(tls)) if !tls.is_empty() => {
            params.insert("security".to_string(), serde_json::Value::String(tls.to_string()));
        }
        Some(serde_json::Value::Bool(true)) => {
            params.insert("security".to_string(), serde_json::Value::String("tls".to_string()));
        }
        _ => {}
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
                .filter(|&p| p > 0)
        })
    });

    if let Some(rest_after_open) = hostport.strip_prefix('[') {
        let Some((ipv6_host, after_close)) = rest_after_open.split_once(']') else {
            return Err("незакрытая скобка IPv6 хоста".into());
        };
        if ipv6_host.trim().is_empty() {
            return Err("пустой IPv6 хост".into());
        }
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

    if let Some((h, p_raw)) = hostport.rsplit_once(':') {
        if !p_raw.is_empty() {
            let (p, mport) = parse_port_or_range(p_raw)?;
            return Ok((h.to_string(), p, mport));
        }
        return Err("пустой порт после :".into());
    }

    let port = query_port
        .or_else(|| default_port_for(protocol))
        .ok_or("нет :порт")?;
    Ok((hostport.to_string(), port, None))
}

fn parse_port_or_range(raw: &str) -> Result<(u16, Option<String>), String> {
    if let Ok(p) = raw.parse::<u16>() {
        if p == 0 {
            return Err("порт 0 недопустим".into());
        }
        return Ok((p, None));
    }
    if !raw.contains(',') && !raw.contains('-') {
        return Err("некорректный порт".into());
    }
    let mut first_port: Option<u16> = None;
    for token in raw.split(',') {
        let token = token.trim();
        if token.is_empty() {
            return Err("пустой сегмент в списке портов".into());
        }
        if let Some((start_s, end_s)) = token.split_once('-') {
            if end_s.contains('-') {
                return Err("некорректный диапазон портов".into());
            }
            let start = start_s
                .trim()
                .parse::<u16>()
                .map_err(|_| "некорректный начальный порт")?;
            let end = end_s
                .trim()
                .parse::<u16>()
                .map_err(|_| "некорректный конечный порт")?;
            if start == 0 || end < start {
                return Err("некорректные границы диапазона портов".into());
            }
            first_port.get_or_insert(start);
        } else {
            let p = token.parse::<u16>().map_err(|_| "некорректный порт")?;
            if p == 0 {
                return Err("порт 0 недопустим".into());
            }
            first_port.get_or_insert(p);
        }
    }
    let p = first_port.ok_or("нет портов")?;
    Ok((p, Some(raw.to_string())))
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

    #[test]
    fn parses_all_supported_protocols_and_default_ports() {
        let cases = [
            ("vless://uuid@vless.example.com?security=reality&pbk=abc&sid=01#VLESS", Protocol::Vless, "vless.example.com", 443),
            ("trojan://p%40ss:word@trojan.example.com?sni=trojan.example.com#Trojan", Protocol::Trojan, "trojan.example.com", 443),
            ("hy2://auth@hy2.example.com?obfs=salamander#HY2", Protocol::Hysteria2, "hy2.example.com", 443),
            ("hysteria://auth@hy1.example.com:36712#HY1", Protocol::Hysteria, "hy1.example.com", 36712),
            ("tuic://uuid:pass@tuic.example.com?congestion_control=bbr#TUIC", Protocol::Tuic, "tuic.example.com", 443),
            ("wg://privkey@wg.example.com?publickey=pub&mtu=1280#WG", Protocol::WireGuard, "wg.example.com", 51820),
            ("wireguard://privkey@10.20.30.40:51821#WG2", Protocol::WireGuard, "10.20.30.40", 51821),
            ("anytls://pass@any.example.com#AnyTLS", Protocol::AnyTls, "any.example.com", 443),
            ("socks5://user:pass@socks.example.com#SOCKS5", Protocol::Socks5, "socks.example.com", 1080),
            ("socks://127.0.0.1:9050#Tor", Protocol::Socks5, "127.0.0.1", 9050),
        ];
        for (link, expected_proto, expected_host, expected_port) in cases {
            let p = parse_link(link).unwrap_or_else(|e| panic!("failed {link}: {e}"));
            assert_eq!(p.protocol, expected_proto, "protocol mismatch for {link}");
            assert_eq!(p.host, expected_host, "host mismatch for {link}");
            assert_eq!(p.port, expected_port, "port mismatch for {link}");
        }
    }

    #[test]
    fn parses_ss_sip002_plain_ss2022_and_urlencoded_userinfo() {
        // SIP002 standard base64 userinfo
        let ui = B64.encode("chacha20-ietf-poly1305:my:secret:pass");
        let p1 = parse_link(&format!("ss://{ui}@ss1.example.com:8388?plugin=v2ray-plugin#SS1")).unwrap();
        assert_eq!(p1.params["method"], "chacha20-ietf-poly1305");
        assert_eq!(p1.params["password"], "my:secret:pass");
        assert_eq!(p1.params["plugin"], "v2ray-plugin");

        // Shadowsocks-2022 plain method:psk1:psk2 with URL-encoded colons
        let p2 = parse_link("ss://2022-blake3-aes-256-gcm%3Akey1%3Akey2@ss2.example.com:443#SS2022").unwrap();
        assert_eq!(p2.params["method"], "2022-blake3-aes-256-gcm");
        assert_eq!(p2.params["password"], "key1:key2");

        // Base64 userinfo with URL-encoded padding %3D
        let ui_padded = B64.encode("aes-128-gcm:pass1").replace('=', "%3D");
        let p3 = parse_link(&format!("ss://{ui_padded}@ss3.example.com:8388#SS3")).unwrap();
        assert_eq!(p3.params["method"], "aes-128-gcm");
        assert_eq!(p3.params["password"], "pass1");

        // Shadowsocks without port must fail (no default port)
        assert!(parse_link("ss://aes-256-gcm:pass@ss4.example.com#NoPort").is_err());
    }

    #[test]
    fn parses_vmess_edge_cases() {
        // Numeric port, boolean tls, bracketed IPv6, BOM inside JSON, #hash overrides ps
        let payload = B64_NO_PAD.encode(
            "\u{FEFF}{\"v\":\"2\",\"ps\":\"FromPS\",\"add\":\"[2001:db8::5]\",\"port\":8443,\"id\":\"uuid-v\",\"aid\":0,\"net\":\"grpc\",\"tls\":true}",
        );
        let p = parse_link(&format!("vmess://{payload}#FromHash%20%F0%9F%9A%80")).unwrap();
        assert_eq!(p.host, "2001:db8::5");
        assert_eq!(p.port, 8443);
        assert_eq!(p.name, "FromHash 🚀");
        assert_eq!(p.params["security"], "tls");
        assert_eq!(p.params["alterId"], "0");

        // port: 0 falls back to 443
        let p_zero = parse_link(&format!(
            "vmess://{}",
            B64.encode(r#"{"add":"v.example.com","port":0,"id":"u"}"#)
        ))
        .unwrap();
        assert_eq!(p_zero.port, 443);

        // Missing host fails
        let bad_host = B64.encode(r#"{"add":"   ","port":443,"id":"u"}"#);
        assert!(parse_link(&format!("vmess://{bad_host}")).is_err());

        // Invalid JSON fails
        let bad_json = B64.encode("{not-json");
        assert!(parse_link(&format!("vmess://{bad_json}")).is_err());
    }

    #[test]
    fn rejects_invalid_ports_hosts_and_ipv6() {
        let invalid_links = [
            "",
            "   ",
            "not-a-url",
            "http://example.com:80",
            "vless://u@:443",
            "vless://u@1.2.3.4:0",
            "vless://u@1.2.3.4:70000",
            "vless://u@1.2.3.4:",
            "vless://u@bad host.com:443",
            "vless://u@[2001:db8::1:443",
            "vless://u@[]:443",
            "vless://u@[2001:db8::1]extra:443",
            "hy2://p@1.2.3.4:0-100",
            "hy2://p@1.2.3.4:500-400",
            "hy2://p@1.2.3.4:443-99999",
            "hy2://p@1.2.3.4:443,,8443",
            "hy2://p@1.2.3.4:1-2-3",
        ];
        for link in invalid_links {
            assert!(
                parse_link(link).is_err(),
                "expected error for invalid link: {link:?}"
            );
        }
    }

    #[test]
    fn handles_unicode_emoji_broken_percent_and_multiline_feeds() {
        // Broken percent sequence in fragment falls back cleanly instead of dropping name
        let p = parse_link("vless://u@1.1.1.1:443#Fast%FFNode").unwrap();
        assert_eq!(p.name, "Fast%FFNode");

        // Multiline wrapped base64 with CRLF and comments inside decoded payload
        let raw = "\u{FEFF}# comment\r\n// another comment\r\n\r\nvless://u1@1.1.1.1:443#Node%201\r\ntrojan://p@2.2.2.2:8443#Node%202\r\n";
        let b64 = B64.encode(raw);
        let wrapped = b64
            .as_bytes()
            .chunks(16)
            .map(|c| std::str::from_utf8(c).unwrap())
            .collect::<Vec<_>>()
            .join("\r\n");
        let res = parse_subscription(&wrapped);
        assert_eq!(res.profiles.len(), 2);
        assert!(res.errors.is_empty());
        assert_eq!(res.profiles[0].name, "Node 1");
        assert_eq!(res.profiles[1].name, "Node 2");
    }

    #[test]
    fn parses_trojan_with_at_in_password_and_query_port() {
        let p = parse_link("trojan://user@pass@example.com:8443?sni=s.example.com#Tr").unwrap();
        assert_eq!(p.host, "example.com");
        assert_eq!(p.port, 8443);

        let p_qport = parse_link("vless://u@[2001:db8::9]?port=2053#IPv6QPort").unwrap();
        assert_eq!(p_qport.host, "2001:db8::9");
        assert_eq!(p_qport.port, 2053);
    }
}
