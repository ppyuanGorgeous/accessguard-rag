// Minimal static file server for the demo frontend - Node built-ins only, no
// dependencies, no build step. The frontend is plain HTML/CSS/JS; this exists
// only because browsers block fetch() from file:// origins, so the page has to
// be served over HTTP to call the backend services.
//
//   node frontend/serve.js [port]
//
// Port defaults to 8090, or set PORT. Runnable from the repo root or from
// inside frontend/ - paths resolve relative to this file, not the cwd.

const http = require("http");
const fs = require("fs");
const path = require("path");

const ROOT = __dirname;
const PORT = Number(process.argv[2] || process.env.PORT || 8090);

const CONTENT_TYPES = {
  ".html": "text/html; charset=utf-8",
  ".js": "text/javascript; charset=utf-8",
  ".css": "text/css; charset=utf-8",
  ".json": "application/json; charset=utf-8",
  ".svg": "image/svg+xml",
  ".ico": "image/x-icon",
  ".png": "image/png",
};

const server = http.createServer((req, res) => {
  const urlPath = decodeURIComponent(req.url.split("?")[0]);
  const relative = urlPath === "/" ? "index.html" : urlPath.replace(/^\/+/, "");

  // Resolve then confirm the result is still inside ROOT: blocks path
  // traversal (e.g. /../../etc/passwd) rather than trusting the URL.
  const filePath = path.resolve(ROOT, relative);
  if (!filePath.startsWith(ROOT + path.sep) && filePath !== path.join(ROOT, "index.html")) {
    res.writeHead(403, { "Content-Type": "text/plain" });
    res.end("403 Forbidden");
    return;
  }

  fs.readFile(filePath, (err, data) => {
    if (err) {
      res.writeHead(404, { "Content-Type": "text/plain" });
      res.end("404 Not Found");
      return;
    }
    res.writeHead(200, {
      "Content-Type": CONTENT_TYPES[path.extname(filePath)] || "application/octet-stream",
      // Always re-read during a demo: no stale UI after an edit.
      "Cache-Control": "no-store",
    });
    res.end(data);
  });
});

server.listen(PORT, () => {
  console.log(`AccessGuard demo frontend: http://localhost:${PORT}`);
  console.log(`Serving ${ROOT}`);
});
