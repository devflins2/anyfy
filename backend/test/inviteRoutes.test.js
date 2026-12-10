const test = require('node:test');
const assert = require('node:assert');
const http = require('node:http');
const app = require('../src/server');
const partyRoomService = require('../src/services/partyRoomService');

function httpRequest(port, path) {
  return new Promise((resolve, reject) => {
    const req = http.request({ hostname: '127.0.0.1', port, path, method: 'GET' }, (res) => {
      let body = '';
      res.on('data', (chunk) => { body += chunk; });
      res.on('end', () => resolve({ status: res.statusCode, headers: res.headers, body }));
    });
    req.on('error', reject);
    req.end();
  });
}

test('Room Code Lookup API - Returns metadata for active room, 410 for expired room, 400 invalid, 404 unknown', async () => {
  const srv = app.listen(0);
  const port = srv.address().port;
  const customCode = 'FM-8890';

  try {
    partyRoomService.createRoom({
      name: 'Midnight Vinyl',
      isPublic: false,
      hostName: 'Alex',
      hostUserId: 'host_inv889',
      customCode
    });

    // Reject duplicate active code
    assert.throws(() => {
      partyRoomService.createRoom({
        name: 'Duplicate Room',
        isPublic: false,
        hostName: 'Other',
        hostUserId: 'host_dup',
        customCode
      });
    }, /already active/i);

    const foundRes = await httpRequest(port, `/api/rooms/${customCode}`);
    assert.strictEqual(foundRes.status, 200);
    const foundJson = JSON.parse(foundRes.body);
    assert.strictEqual(foundJson.success, true);
    assert.strictEqual(foundJson.room.code, customCode);
    assert.strictEqual(foundJson.room.name, 'Midnight Vinyl');
    assert.strictEqual(foundJson.room.hostName, 'Alex');
    assert.strictEqual(foundJson.room.participantCount, 1);

    // Expired/ended room returns 410 ROOM_EXPIRED
    partyRoomService.endRoom({ code: customCode, userId: 'host_inv889' });
    const expiredRes = await httpRequest(port, `/api/rooms/${customCode}`);
    assert.strictEqual(expiredRes.status, 410);
    const expiredJson = JSON.parse(expiredRes.body);
    assert.strictEqual(expiredJson.success, false);
    assert.strictEqual(expiredJson.errorCode, 'ROOM_EXPIRED');

    // Invalid code format returns 400 INVALID_CODE
    const invalidRes = await httpRequest(port, '/api/rooms/!@');
    assert.strictEqual(invalidRes.status, 400);
    const invalidJson = JSON.parse(invalidRes.body);
    assert.strictEqual(invalidJson.errorCode, 'INVALID_CODE');

    const missingRes = await httpRequest(port, '/api/rooms/DOESNOTEXIST99');
    assert.strictEqual(missingRes.status, 404);
    const missingJson = JSON.parse(missingRes.body);
    assert.strictEqual(missingJson.success, false);
    assert.strictEqual(missingJson.errorCode, 'ROOM_NOT_FOUND');
  } finally {
    partyRoomService.rooms.delete(customCode);
    partyRoomService.expiredRoomCodes.delete(customCode);
    await new Promise((resolve) => srv.close(resolve));
  }
});

test('Legacy Invite Route - Shows room-code-only notice and safely escapes XSS payloads without link auto-join', async () => {
  const srv = app.listen(0);
  const port = srv.address().port;

  try {
    const res = await httpRequest(port, '/join?code=%3Cscript%3Ealert(1)%3C/script%3E');
    assert.strictEqual(res.status, 200);
    assert.match(res.headers['content-type'] || '', /text\/html/i);
    assert.ok(!res.body.includes('<script>alert(1)</script>'));
    assert.match(res.body, /Join Using Room Code/);
    assert.match(res.body, /Room Codes/i);
    assert.ok(!res.body.includes('anyfy://together?code='));
    assert.match(res.body, /https:\/\/github\.com\/devflins2\/anyfy\/releases\/latest/);
  } finally {
    await new Promise((resolve) => srv.close(resolve));
  }
});

test('Digital Asset Links - Serves valid production fingerprint JSON for App Links autoVerify', async () => {
  const srv = app.listen(0);
  const port = srv.address().port;

  try {
    const res = await httpRequest(port, '/.well-known/assetlinks.json');
    assert.strictEqual(res.status, 200);
    assert.match(res.headers['content-type'] || '', /application\/json/i);
    const parsed = JSON.parse(res.body);
    assert.ok(Array.isArray(parsed) && parsed.length === 1);
    const entry = parsed[0];
    assert.deepStrictEqual(entry.relation, ['delegate_permission/common.handle_all_urls']);
    assert.strictEqual(entry.target.namespace, 'android_app');
    assert.strictEqual(entry.target.package_name, 'com.aistudio.flinsmusic.zrqv');
    assert.deepStrictEqual(entry.target.sha256_cert_fingerprints, [
      '73:84:51:16:61:E9:7D:45:2A:00:3D:CA:98:06:56:45:60:A7:42:8E:79:AF:12:63:99:F7:C9:22:03:A3:8E:D5'
    ]);
  } finally {
    await new Promise((resolve) => srv.close(resolve));
  }
});
