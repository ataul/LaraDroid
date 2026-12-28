use std::env;
use std::io::{Read, Write};
use std::net::{TcpListener, TcpStream};
use std::thread;

const APP_NAME: &str = "__APP_NAME__";

const INDEX_HTML: &str = r#"<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>{{APP}} · Rust</title>
<style>
  * { box-sizing: border-box; }
  body { margin: 0; font-family: system-ui, -apple-system, "Segoe UI", Roboto, sans-serif; background: #fff5f0; color: #1f2937; min-height: 100vh; display: flex; align-items: center; justify-content: center; padding: 24px; }
  .card { max-width: 560px; width: 100%; background: #fff; border-radius: 18px; padding: 32px 28px; box-shadow: 0 18px 40px rgba(255, 45, 32, 0.12); }
  .badge { display: inline-block; padding: 4px 10px; border-radius: 999px; background: #ffe4dc; color: #b91c1c; font-size: 12px; font-weight: 600; letter-spacing: .03em; text-transform: uppercase; }
  h1 { margin: 16px 0 8px; font-size: 30px; }
  p { margin: 0 0 16px; line-height: 1.5; color: #4b5563; }
  a { color: #e11d48; font-weight: 600; text-decoration: none; }
  code { background: #f3f4f6; padding: 2px 6px; border-radius: 6px; }
</style>
</head>
<body>
  <main class="card">
    <span class="badge">Rust runtime</span>
    <h1>{{APP}}</h1>
    <p>Your Rust web app is running on LaraDroid. Routes live in <code>src/main.rs</code>.</p>
    <p><a href="/api/hello">GET /api/hello</a></p>
  </main>
</body>
</html>"#;

fn main() {
    let addr = env::var("ADDR").unwrap_or_else(|_| {
        let port = env::var("PORT").unwrap_or_else(|_| "8000".to_string());
        format!("127.0.0.1:{}", port)
    });
    let listener = TcpListener::bind(&addr).expect("failed to bind address");
    println!("{} listening on http://{}", APP_NAME, addr);

    for stream in listener.incoming() {
        if let Ok(stream) = stream {
            thread::spawn(move || handle(stream));
        }
    }
}

fn handle(mut stream: TcpStream) {
    let mut buf = [0u8; 4096];
    let n = match stream.read(&mut buf) {
        Ok(n) if n > 0 => n,
        _ => return,
    };
    let request = String::from_utf8_lossy(&buf[..n]);
    let path = request
        .lines()
        .next()
        .and_then(|line| line.split_whitespace().nth(1))
        .unwrap_or("/");

    let (status, content_type, body) = match path {
        "/" => (
            "200 OK",
            "text/html; charset=utf-8",
            INDEX_HTML.replace("{{APP}}", APP_NAME),
        ),
        "/api/hello" => (
            "200 OK",
            "application/json",
            format!(
                "{{\"app\":\"{}\",\"runtime\":\"rust\",\"message\":\"Hello from your Rust app\"}}",
                APP_NAME
            ),
        ),
        _ => ("404 Not Found", "text/plain; charset=utf-8", "Not Found".to_string()),
    };

    let response = format!(
        "HTTP/1.1 {}\r\nContent-Type: {}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
        status,
        content_type,
        body.len(),
        body
    );
    let _ = stream.write_all(response.as_bytes());
    let _ = stream.flush();
}
