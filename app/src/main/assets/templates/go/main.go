package main

import (
	"encoding/json"
	"fmt"
	"log"
	"net/http"
	"os"
	"strings"
)

const appName = "__APP_NAME__"

const indexHTML = `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>{{APP}} · Go</title>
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
    <span class="badge">Go runtime</span>
    <h1>{{APP}}</h1>
    <p>Your Go web app is running on LaraDroid. Routes live in <code>main.go</code>.</p>
    <p><a href="/api/hello">GET /api/hello</a></p>
  </main>
</body>
</html>`

func main() {
	port := os.Getenv("PORT")
	if port == "" {
		port = "8000"
	}
	addr := os.Getenv("ADDR")
	if addr == "" {
		addr = "127.0.0.1:" + port
	}

	mux := http.NewServeMux()
	mux.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/" {
			http.NotFound(w, r)
			return
		}
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		fmt.Fprint(w, strings.ReplaceAll(indexHTML, "{{APP}}", appName))
	})
	mux.HandleFunc("/api/hello", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		json.NewEncoder(w).Encode(map[string]string{
			"app":     appName,
			"runtime": "go",
			"message": "Hello from your Go app",
		})
	})

	log.Printf("%s listening on http://%s", appName, addr)
	log.Fatal(http.ListenAndServe(addr, mux))
}
