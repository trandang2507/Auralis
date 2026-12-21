'use strict';

const http = require('http');
const os = require('os');

/**
 * Auralis Connect — Local Wi-Fi LAN Remote Control bridge.
 * Lets the operator open `http://<PC-LAN-IP>:47921` on their phone (same Wi-Fi)
 * to inspect live playback and trigger Play/Pause, Next, Previous, and Volume on Desktop.
 */
class AuralisConnectServer {
  constructor(onCommand) {
    this.onCommand = onCommand;
    this.server = null;
    this.port = 47921;
    this.latestState = {
      title: 'Chưa phát bài hát nào',
      artist: 'Auralis Desktop',
      artworkUrl: '',
      isPlaying: false,
      positionMs: 0,
      durationMs: 0,
      volume: 0.85
    };
  }

  getLanAddresses() {
    const nets = os.networkInterfaces();
    const addrs = [];
    for (const iface of Object.values(nets)) {
      for (const info of iface || []) {
        if (info.family === 'IPv4' && !info.internal) {
          addrs.push(info.address);
        }
      }
    }
    return addrs;
  }

  updateState(st) {
    this.latestState = { ...this.latestState, ...st };
  }

  async start() {
    if (this.server) return this.getStatus();
    this.server = http.createServer((req, res) => {
      res.setHeader('Access-Control-Allow-Origin', '*');
      res.setHeader('Access-Control-Allow-Methods', 'GET, POST, OPTIONS');
      res.setHeader('Access-Control-Allow-Headers', 'Content-Type');
      if (req.method === 'OPTIONS') {
        res.writeHead(204);
        res.end();
        return;
      }

      if (req.url === '/api/state' && req.method === 'GET') {
        res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
        res.end(JSON.stringify(this.latestState));
        return;
      }

      if (req.url === '/api/command' && req.method === 'POST') {
        let raw = '';
        req.on('data', (chunk) => { raw += chunk; });
        req.on('end', () => {
          try {
            const cmd = JSON.parse(raw || '{}');
            this.onCommand(cmd);
            res.writeHead(200, { 'Content-Type': 'application/json' });
            res.end(JSON.stringify({ ok: true }));
          } catch {
            res.writeHead(400);
            res.end(JSON.stringify({ ok: false }));
          }
        });
        return;
      }

      // Mobile-ready Liquid Glass Remote Control web page
      res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
      res.end(REMOTE_HTML);
    });

    await new Promise((resolve) => {
      this.server.once('error', () => {
        this.server.listen(0, '0.0.0.0', () => {
          this.port = this.server.address().port;
          resolve();
        });
      });
      this.server.listen(this.port, '0.0.0.0', () => {
        this.port = this.server.address().port;
        resolve();
      });
    });
    return this.getStatus();
  }

  stop() {
    if (this.server) {
      this.server.close();
      this.server = null;
    }
  }

  getStatus() {
    const ips = this.getLanAddresses();
    const primary = ips[0] || '127.0.0.1';
    return {
      running: Boolean(this.server),
      hostname: os.hostname(),
      port: this.port,
      url: `http://${primary}:${this.port}`,
      addresses: ips.map((ip) => `http://${ip}:${this.port}`)
    };
  }
}

const REMOTE_HTML = `<!doctype html>
<html lang="vi">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1" />
<title>Auralis Connect — Điều khiển từ xa</title>
<style>
  body { margin:0; font-family: system-ui, -apple-system, sans-serif; background:#090A0E; color:#F5F6FA; display:flex; align-items:center; justify-content:center; min-height:100vh; padding:24px; box-sizing:border-box; }
  .card { width:100%; max-width:360px; background:rgba(24,26,34,.85); border:1px solid rgba(255,255,255,.1); border-radius:28px; padding:24px; text-align:center; backdrop-filter:blur(20px); }
  .art { width:220px; height:220px; border-radius:20px; object-fit:cover; background:#191B24; margin:0 auto 18px; display:block; box-shadow:0 18px 40px rgba(0,0,0,.5); }
  h2 { margin:0 0 6px; font-size:20px; }
  p { margin:0 0 22px; color:#9BA1B2; font-size:14px; }
  .row { display:flex; align-items:center; justify-content:center; gap:20px; margin-bottom:22px; }
  button { border:none; border-radius:999px; cursor:pointer; background:rgba(255,255,255,.1); color:#fff; width:54px; height:54px; font-size:20px; }
  button.play { width:68px; height:68px; background:#fff; color:#090A0E; font-size:24px; }
  input[type=range] { width:100%; accent-color:#fff; }
  .tag { font-size:11px; letter-spacing:.08em; color:#8D93A4; margin-bottom:14px; }
</style>
</head>
<body>
  <div class="card">
    <div class="tag">AURALIS CONNECT • LAN REMOTE</div>
    <img id="art" class="art" src="" alt="" />
    <h2 id="title">Đang kết nối...</h2>
    <p id="artist">Auralis Desktop</p>
    <div class="row">
      <button onclick="send({type:'prev'})">⏮</button>
      <button id="playBtn" class="play" onclick="send({type:'toggle'})">▶</button>
      <button onclick="send({type:'next'})">⏭</button>
    </div>
    <input id="vol" type="range" min="0" max="100" value="85" oninput="send({type:'volume',value:this.value/100})" />
  </div>
  <script>
    async function send(cmd){ await fetch('/api/command',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(cmd)}); }
    async function poll(){
      try {
        const r = await fetch('/api/state'); const s = await r.json();
        document.getElementById('title').textContent = s.title || 'Chưa phát bài hát';
        document.getElementById('artist').textContent = s.artist || 'Auralis Desktop';
        document.getElementById('playBtn').textContent = s.isPlaying ? '⏸' : '▶';
        if (s.artworkUrl) document.getElementById('art').src = s.artworkUrl;
        document.getElementById('vol').value = Math.round((s.volume ?? 0.85)*100);
      } catch {}
    }
    poll(); setInterval(poll, 1200);
  </script>
</body>
</html>`;

module.exports = { AuralisConnectServer };
