'use strict';

const express = require('express');
const os = require('os');
const path = require('path');

const PORT = Number(process.env.PORT || 8080);
const TOKEN = process.env.AUDIT_TOKEN || 'test-token-123';
const ALLOWED_COMMANDS = new Set(['vibrate', 'ping']);

// QR в консоли — необязательная зависимость: без неё сервер работает как раньше.
let qrcode = null;
try {
  qrcode = require('qrcode-terminal');
} catch (err) {
  qrcode = null;
}

function lanUrls(port) {
  const urls = [];
  const interfaces = os.networkInterfaces();
  for (const name of Object.keys(interfaces)) {
    for (const net of interfaces[name] || []) {
      if (net.family === 'IPv4' && !net.internal) {
        urls.push(`http://${net.address}:${port}`);
      }
    }
  }
  return urls;
}

const app = express();
app.use(express.json({ limit: '10mb' }));

// ---------------------------------------------------------------------------
// In-memory state: last report, last contact time, pending command queue
// ---------------------------------------------------------------------------
let report = null;
let lastSeen = null;
const commands = [];
let commandSeq = 0;

function auth(req, res, next) {
  const token = req.get('x-token');
  if (!token || token !== TOKEN) {
    return res.status(401).json({ ok: false, error: 'invalid or missing x-token header' });
  }
  next();
}

app.use(express.static(path.join(__dirname, 'public')));

app.get('/', (req, res) => {
  res.sendFile(path.join(__dirname, 'public', 'index.html'));
});

// Client -> server: push a report, receive the queued commands.
app.post('/sync', auth, (req, res) => {
  const body = req.body;
  if (!body || typeof body !== 'object' || Array.isArray(body)) {
    return res.status(400).json({ ok: false, error: 'JSON object body expected' });
  }
  // Accept both a bare report object and { "report": {...} } wrapper.
  report = body.report && typeof body.report === 'object' ? body.report : body;
  lastSeen = Date.now();

  const pending = commands.splice(0, commands.length);
  console.log(
    `[${new Date(lastSeen).toISOString()}] /sync from "${report.device || 'unknown'}"` +
      ` -> ${pending.length} command(s) delivered`
  );
  res.json({ ok: true, commands: pending.map((c) => c.command), serverTime: lastSeen });
});

// Remote -> server: read the last report.
app.get('/report', auth, (req, res) => {
  res.json({ ok: true, report, lastSeen });
});

// Remote -> server: enqueue a command for the client.
app.post('/command', auth, (req, res) => {
  const command = req.body && req.body.command;
  if (typeof command !== 'string' || !ALLOWED_COMMANDS.has(command)) {
    return res.status(400).json({
      ok: false,
      error: 'unknown command',
      allowed: Array.from(ALLOWED_COMMANDS),
    });
  }
  const entry = { id: ++commandSeq, command, ts: Date.now() };
  commands.push(entry);
  console.log(
    `[${new Date(entry.ts).toISOString()}] queued command #${entry.id} "${command}"` +
      ` (pending: ${commands.length})`
  );
  res.json({ ok: true, queued: entry, pending: commands.length });
});

// Unauthenticated liveness probe, no report data leaked.
app.get('/health', (req, res) => {
  res.json({ ok: true, hasReport: report !== null, lastSeen, pending: commands.length });
});

app.listen(PORT, '0.0.0.0', () => {
  const urls = lanUrls(PORT);
  console.log(`audit-server listening on http://0.0.0.0:${PORT}`);
  console.log(`x-token: ${TOKEN}`);
  console.log('');
  console.log('Веб-пульт — откройте на втором телефоне (та же Wi-Fi-сеть):');
  console.log(`  http://localhost:${PORT}/`);
  urls.forEach((url) => console.log(`  ${url}/`));
  if (qrcode && urls.length > 0) {
    console.log('');
    console.log('QR-код для второго телефона:');
    qrcode.generate(`${urls[0]}/`, { small: true });
  }
  console.log('');
});
