const express = require('express');
const http = require('http');
const { Server } = require('socket.io');
const cors = require('cors');
const helmet = require('helmet');
const serverRoutes = require('./routes/servers');
const partyRoomService = require('./services/partyRoomService');
const initPartySocket = require('./services/partySocket');

const app = express();
const PORT = process.env.PORT || 8080;

// Security Middleware
app.use(helmet());
app.use(cors({
  origin: '*', // Configurable for mobile client access
  methods: ['GET', 'POST', 'PUT', 'DELETE'],
  allowedHeaders: ['Content-Type', 'Authorization', 'X-Admin-Token']
}));

app.use(express.json({ limit: '100kb' }));

// Health Check
app.get('/health', (req, res) => {
  res.json({
    status: 'ok',
    service: 'FlinsMusic Server Management API',
    timestamp: Date.now()
  });
});

// Together Listening 2.0 - Public Rooms Discovery
app.get('/api/rooms/public', (req, res) => {
  try {
    const query = req.query.q || req.query.query || '';
    const limit = parseInt(req.query.limit, 10) || 50;
    const rooms = partyRoomService.getPublicRooms({ query, limit });
    res.json({ success: true, rooms });
  } catch (err) {
    res.status(500).json({ error: err.message });
  }
});

// Together Listening - Room Code Validation & Safe Metadata Lookup
app.get('/api/rooms/:code', (req, res) => {
  try {
    const rawCode = String(req.params.code || '').trim();
    const lookup = partyRoomService.lookupRoom(rawCode);
    if (lookup.status !== 200 || !lookup.room) {
      return res.status(lookup.status).json({
        success: false,
        errorCode: lookup.errorCode || 'ROOM_NOT_FOUND',
        error: lookup.error || 'Room not found or has ended.'
      });
    }
    const room = lookup.room;
    return res.json({
      success: true,
      room: {
        roomId: room.id,
        code: room.code,
        name: room.name,
        description: room.description || '',
        hostName: room.hostName || 'Host',
        visibility: room.visibility || (room.isPublic ? 'PUBLIC' : 'PRIVATE'),
        isPublic: Boolean(room.isPublic),
        isLocked: Boolean(room.isLocked),
        participantCount: room.participants ? room.participants.size : 0,
        maxParticipants: room.maxParticipants || 20,
        isPlaying: Boolean(room.isPlaying),
        currentTrack: room.currentTrack
          ? {
              id: room.currentTrack.id,
              title: room.currentTrack.title,
              artist: room.currentTrack.artist,
              artwork: room.currentTrack.artwork || ''
            }
          : null
      }
    });
  } catch (err) {
    return res.status(500).json({ success: false, error: err.message });
  }
});

// Explicit JSON endpoint for validating a room code
app.post('/api/rooms/validate', (req, res) => {
  try {
    const rawCode = String(req.body?.code || '').trim();
    const lookup = partyRoomService.lookupRoom(rawCode);
    if (lookup.status !== 200 || !lookup.room) {
      return res.status(lookup.status).json({
        success: false,
        errorCode: lookup.errorCode || 'ROOM_NOT_FOUND',
        error: lookup.error || 'Room not found or has ended.'
      });
    }
    const room = lookup.room;
    return res.json({
      success: true,
      room: {
        roomId: room.id,
        code: room.code,
        name: room.name,
        description: room.description || '',
        hostName: room.hostName || 'Host',
        visibility: room.visibility || (room.isPublic ? 'PUBLIC' : 'PRIVATE'),
        isPublic: Boolean(room.isPublic),
        isLocked: Boolean(room.isLocked),
        participantCount: room.participants ? room.participants.size : 0,
        maxParticipants: room.maxParticipants || 20,
        isPlaying: Boolean(room.isPlaying),
        currentTrack: room.currentTrack
          ? {
              id: room.currentTrack.id,
              title: room.currentTrack.title,
              artist: room.currentTrack.artist,
              artwork: room.currentTrack.artwork || ''
            }
          : null
      }
    });
  } catch (err) {
    return res.status(500).json({ success: false, error: err.message });
  }
});

function escapeHtml(value) {
  return String(value || '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function renderTogetherJoinPage(req, res) {
  const rawCode = String(req.query.code || req.params.code || '').trim().toUpperCase().slice(0, 24);
  const safeCode = escapeHtml(rawCode);
  const room = rawCode ? partyRoomService.getRoom(rawCode) : null;
  const installUrl = 'https://github.com/devflins2/anyfy/releases/latest';
  const roomSummaryHtml = room
    ? `<p class="meta"><strong>${escapeHtml(room.name)}</strong> &bull; Host: ${escapeHtml(room.hostName)} &bull; ${room.participants ? room.participants.size : 0}/${room.maxParticipants || 20} listeners</p>`
    : '<p class="meta">Together Listening now uses <strong>Room Codes</strong> instead of invitation links.</p>';

  res.setHeader('Content-Type', 'text/html; charset=utf-8');
  return res.status(200).send(`<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Anyfy Together — Join With Room Code${safeCode ? ` (${safeCode})` : ''}</title>
  <style>
    body { margin: 0; font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; background: #101010; color: #f0f0f0; display: flex; min-height: 100vh; align-items: center; justify-content: center; padding: 24px; }
    .card { max-width: 440px; width: 100%; background: #1c1c1c; border: 1px solid #353535; border-radius: 20px; padding: 28px; box-sizing: border-box; text-align: center; }
    .overline { font-size: 11px; letter-spacing: 0.16em; text-transform: uppercase; color: #9e9e9e; margin: 0 0 8px; }
    h1 { font-size: 24px; margin: 0 0 12px; color: #ffffff; }
    .meta { font-size: 14px; color: #cfcfcf; margin: 0 0 18px; line-height: 1.5; }
    .code-box { background: #141414; border: 1px solid #3c3c3c; border-radius: 14px; padding: 14px 16px; font-size: 24px; font-weight: 700; letter-spacing: 0.14em; color: #ffffff; margin: 0 0 18px; }
    .btn-secondary { display: inline-block; width: 100%; box-sizing: border-box; padding: 12px 18px; border-radius: 12px; background: #262626; border: 1px solid #3d3d3d; color: #f0f0f0; text-decoration: none; font-weight: 600; font-size: 14px; }
    .hint { font-size: 12px; color: #8c8c8c; margin-top: 16px; line-height: 1.5; }
  </style>
</head>
<body>
  <main class="card">
    <p class="overline">Anyfy Together</p>
    <h1>Join Using Room Code</h1>
    ${roomSummaryHtml}
    ${safeCode ? `<div class="code-box">${safeCode}</div>` : ''}
    <p class="meta">Open the <strong>Anyfy</strong> app, go to the <strong>Together</strong> tab, and enter the room code shared by your host.</p>
    <a class="btn-secondary" href="${escapeHtml(installUrl)}" rel="noopener">Get Anyfy App</a>
    <p class="hint">Invitation links have been retired. Ask the host for their current room code (for example <strong>FM-2269</strong>).</p>
  </main>
</body>
</html>`);
}

app.get('/join', renderTogetherJoinPage);
app.get('/join/:code', renderTogetherJoinPage);
app.get('/together', renderTogetherJoinPage);

// Android Digital Asset Links for Verified App Links
app.get('/.well-known/assetlinks.json', (req, res) => {
  res.setHeader('Content-Type', 'application/json');
  res.setHeader('Cache-Control', 'public, max-age=3600');
  return res.status(200).json([
    {
      relation: ['delegate_permission/common.handle_all_urls'],
      target: {
        namespace: 'android_app',
        package_name: 'com.aistudio.flinsmusic.zrqv',
        sha256_cert_fingerprints: [
          '73:84:51:16:61:E9:7D:45:2A:00:3D:CA:98:06:56:45:60:A7:42:8E:79:AF:12:63:99:F7:C9:22:03:A3:8E:D5'
        ]
      }
    }
  ]);
});

// API Routes
app.use('/api', serverRoutes);

// 404 Handler
app.use((req, res) => {
  res.status(404).json({ error: 'Endpoint not found' });
});

// Global Error Handler
app.use((err, req, res, next) => {
  console.error('Unhandled error:', err.message);
  res.status(500).json({ error: 'Internal server error' });
});

const server = http.createServer(app);
const io = new Server(server, {
  pingInterval: 20000,
  pingTimeout: 60000,
  connectTimeout: 20000,
  allowEIO3: true,
  cors: {
    origin: '*',
    methods: ['GET', 'POST']
  }
});

initPartySocket(io);

app.server = server;
app.io = io;

if (require.main === module) {
  server.listen(PORT, () => {
    console.log(`FlinsMusic Server Management & Together Party Backend running on port ${PORT}`);
  });
}

module.exports = app;

