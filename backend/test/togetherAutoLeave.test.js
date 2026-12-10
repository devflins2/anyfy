const test = require('node:test');
const assert = require('node:assert');
const { io: Client } = require('socket.io-client');
const app = require('../src/server');
const partyRoomService = require('../src/services/partyRoomService');

let server;
let serverPort;
const clientSockets = [];

function createClientSocket() {
  const s = Client(`http://localhost:${serverPort}`, {
    transports: ['websocket'],
    forceNew: true,
    reconnection: false
  });
  clientSockets.push(s);
  return s;
}

function waitFor(socket, event, predicate = null, timeoutMs = 4000) {
  return new Promise((resolve, reject) => {
    if (event === 'connect' && socket.connected) {
      return resolve();
    }
    const timer = setTimeout(() => {
      socket.off(event, listener);
      reject(new Error(`Timed out waiting for event "${event}" after ${timeoutMs}ms`));
    }, timeoutMs);

    const listener = (data) => {
      if (!predicate || predicate(data)) {
        clearTimeout(timer);
        socket.off(event, listener);
        resolve(data);
      }
    };
    socket.on(event, listener);
  });
}

function emitAck(socket, event, payload) {
  return new Promise((resolve) => {
    socket.emit(event, payload, (res) => resolve(res));
  });
}

test.before(async () => {
  server = app.server;
  await new Promise((resolve) => {
    server.listen(0, () => {
      serverPort = server.address().port;
      resolve();
    });
  });
});

test.afterEach(() => {
  partyRoomService.resetDefaultTimeouts();
});

test.after(async () => {
  clientSockets.forEach((s) => {
    try { s.close(); } catch (_) {}
  });
  if (app.io) app.io.close();
  if (server) await new Promise((r) => server.close(r));
});

test('AutoLeave - Backend uses mobile-resilient Socket.IO timeouts and 3m/5m grace periods', () => {
  assert.strictEqual(app.io.opts.pingInterval, 20000);
  assert.strictEqual(app.io.opts.pingTimeout, 60000);
  assert.strictEqual(partyRoomService.participantGraceMs, 180000);
  assert.strictEqual(partyRoomService.hostGraceMs, 300000);
});

test('AutoLeave - Heartbeats keep participant alive and cancel disconnect grace timer', async () => {
  partyRoomService.configureTimeouts({ participantGraceMs: 250, hostGraceMs: 400, emptyRoomTtlMs: 400 });
  const host = createClientSocket();
  const listener = createClientSocket();
  await waitFor(host, 'connect');
  await waitFor(listener, 'connect');

  await emitAck(host, 'room:create', {
    code: 'FM-HB01',
    name: 'Long Session Room',
    isPublic: false,
    hostName: 'HostA',
    userId: 'usr_host_hb01'
  });
  await emitAck(listener, 'room:join', {
    code: 'FM-HB01',
    userId: 'usr_listener_hb01',
    userName: 'ListenerB'
  });

  // Send repeated heartbeats well beyond grace timeout window to confirm zero accidental expiry
  for (let i = 0; i < 4; i++) {
    const ackPromise = waitFor(listener, 'room:heartbeat:ack', (d) => d && d.ok === true);
    listener.emit('room:heartbeat', { code: 'FM-HB01', userId: 'usr_listener_hb01' });
    const ack = await ackPromise;
    assert.strictEqual(ack.ok, true);
    await new Promise((r) => setTimeout(r, 90));
  }

  const room = partyRoomService.getRoom('FM-HB01');
  assert.ok(room);
  assert.ok(room.participants.has('usr_listener_hb01'));
  assert.strictEqual(room.participants.get('usr_listener_hb01').status, 'ONLINE');
});

test('AutoLeave - Temporary participant disconnect and rejoin within grace restores membership & queue without redundant join spam', async () => {
  partyRoomService.configureTimeouts({ participantGraceMs: 800, hostGraceMs: 1200, emptyRoomTtlMs: 1200 });
  const host = createClientSocket();
  const listener1 = createClientSocket();
  await waitFor(host, 'connect');
  await waitFor(listener1, 'connect');

  await emitAck(host, 'room:create', {
    code: 'FM-RCN1',
    name: 'Reconnect Room',
    isPublic: false,
    hostName: 'HostA',
    userId: 'usr_host_rcn1'
  });
  await emitAck(listener1, 'room:join', {
    code: 'FM-RCN1',
    userId: 'usr_part_rcn1',
    userName: 'Alice'
  });
  await emitAck(host, 'queue:add', {
    code: 'FM-RCN1',
    userId: 'usr_host_rcn1',
    opId: 'op_rcn_1',
    track: { id: 'yt_abc12345678', title: 'Track One', artist: 'Artist One', durationSeconds: 210 }
  });

  // Track if redundant room:member-joined fires on rejoin
  let memberJoinedCount = 0;
  host.on('room:member-joined', () => { memberJoinedCount++; });

  // Simulate network drop on participant
  listener1.close();
  await new Promise((r) => setTimeout(r, 120));

  const midRoom = partyRoomService.getRoom('FM-RCN1');
  assert.ok(midRoom);
  assert.ok(midRoom.participants.has('usr_part_rcn1'));
  assert.strictEqual(midRoom.participants.get('usr_part_rcn1').status, 'DISCONNECTED');

  // Reconnect on new socket (Wi-Fi -> Mobile Data handoff) within grace window
  const listener2 = createClientSocket();
  await waitFor(listener2, 'connect');
  const rejoinRes = await emitAck(listener2, 'room:rejoin', {
    code: 'FM-RCN1',
    userId: 'usr_part_rcn1',
    userName: 'Alice'
  });

  assert.strictEqual(rejoinRes.success, true);
  assert.strictEqual(rejoinRes.isReconnect, true);
  assert.strictEqual(rejoinRes.room.sharedQueue.length, 1);
  assert.strictEqual(rejoinRes.participant.id, 'usr_part_rcn1');
  assert.strictEqual(rejoinRes.participant.isHost, false);
  assert.strictEqual(memberJoinedCount, 0);

  // Ensure original grace window passes WITHOUT ejecting reconnected participant
  await new Promise((r) => setTimeout(r, 900));
  const afterRoom = partyRoomService.getRoom('FM-RCN1');
  assert.ok(afterRoom.participants.has('usr_part_rcn1'));
  assert.strictEqual(afterRoom.participants.get('usr_part_rcn1').status, 'ONLINE');
});

test('AutoLeave - Temporary host disconnect preserves room and restores host role on reconnect without promoting participant', async () => {
  partyRoomService.configureTimeouts({ participantGraceMs: 600, hostGraceMs: 900, emptyRoomTtlMs: 900 });
  const host1 = createClientSocket();
  const listener = createClientSocket();
  await waitFor(host1, 'connect');
  await waitFor(listener, 'connect');

  await emitAck(host1, 'room:create', {
    code: 'FM-HOST1',
    name: 'Host Recovery Room',
    isPublic: true,
    hostName: 'DJHost',
    userId: 'usr_host_rec1'
  });
  await emitAck(listener, 'room:join', {
    code: 'FM-HOST1',
    userId: 'usr_guest_rec1',
    userName: 'GuestOne'
  });

  let roomEndedPrematurely = false;
  listener.on('room:ended', () => { roomEndedPrematurely = true; });

  // Simulate host network drop / screen lock / app switch
  host1.close();
  await new Promise((r) => setTimeout(r, 150));

  const recoveringRoom = partyRoomService.getRoom('FM-HOST1');
  assert.ok(recoveringRoom);
  assert.strictEqual(recoveringRoom.isHostRecovering, true);
  assert.strictEqual(recoveringRoom.participants.get('usr_guest_rec1').isHost, false);
  assert.strictEqual(roomEndedPrematurely, false);

  // Host reconnects within grace period
  const host2 = createClientSocket();
  await waitFor(host2, 'connect');
  const rejoinRes = await emitAck(host2, 'room:rejoin', {
    code: 'FM-HOST1',
    userId: 'usr_host_rec1',
    userName: 'DJHost',
    isHost: true
  });

  assert.strictEqual(rejoinRes.success, true);
  assert.strictEqual(rejoinRes.room.isHostRecovering, false);
  assert.strictEqual(rejoinRes.participant.isHost, true);
  assert.strictEqual(rejoinRes.room.participants.length, 2);
  assert.strictEqual(roomEndedPrematurely, false);
});

test('AutoLeave - Intentional room:leave removes only leaver immediately while grace expiration removes permanently absent participant', async () => {
  partyRoomService.configureTimeouts({ participantGraceMs: 220, hostGraceMs: 600, emptyRoomTtlMs: 600 });
  const host = createClientSocket();
  const listenerA = createClientSocket();
  const listenerB = createClientSocket();
  await waitFor(host, 'connect');
  await waitFor(listenerA, 'connect');
  await waitFor(listenerB, 'connect');

  await emitAck(host, 'room:create', {
    code: 'FM-EXP1',
    name: 'Leave vs Expiry Room',
    isPublic: false,
    hostName: 'Host',
    userId: 'usr_host_exp1'
  });
  await emitAck(listenerA, 'room:join', { code: 'FM-EXP1', userId: 'usr_a', userName: 'Alice' });
  await emitAck(listenerB, 'room:join', { code: 'FM-EXP1', userId: 'usr_b', userName: 'Bob' });

  // Alice presses Leave intentionally -> removed immediately, Bob & Host stay
  const aliceLeftNotice = waitFor(host, 'room:member-left', (d) => d && d.userId === 'usr_a');
  await emitAck(listenerA, 'room:leave', { code: 'FM-EXP1', userId: 'usr_a' });
  await aliceLeftNotice;

  const midRoom = partyRoomService.getRoom('FM-EXP1');
  assert.strictEqual(midRoom.participants.has('usr_a'), false);
  assert.strictEqual(midRoom.participants.has('usr_b'), true);

  // Bob drops offline and never reconnects past participantGraceMs -> removed only after expiry
  const bobExpiredNotice = waitFor(host, 'room:member-left', (d) => d && d.userId === 'usr_b' && d.permanent === true);
  listenerB.close();
  const expiryEvent = await bobExpiredNotice;
  assert.strictEqual(expiryEvent.reason, 'session_expired');
  assert.strictEqual(midRoom.participants.has('usr_b'), false);
  assert.strictEqual(midRoom.participants.has('usr_host_exp1'), true);
});
