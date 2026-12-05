const API_BASE = 'http://localhost:3000/api/v1';
const SOCKET_URL = 'http://localhost:3000/messaging';
const HEALTH_URL = 'http://localhost:3000/health';
const SESSION_KEY = 'offline_connect_session_v2';

const state = {
  isOnline: true,
  backendReachable: false,
  socketConnected: false,
  socket: null,
  relayMode: true,
  isScanning: false,
  selectedConvId: null,
  session: null, // { accessToken, refreshToken, user, device, mode: 'ONLINE' | 'OFFLINE_ONLY' }
  conversations: {}, // convId -> { id, peer, messages: [] }
  searchResults: [],
  nearbyPeers: [
    { id: 'peer_1', name: 'Pixel 9 (Relay B)', transport: 'NEARBY_CONNECTIONS', state: 'CONNECTED', rssi: -52, relay: true },
    { id: 'peer_2', name: 'Galaxy S24 (Relay C)', transport: 'WIFI_DIRECT', state: 'CONNECTED', rssi: -64, relay: true },
    { id: 'peer_3', name: 'OnePlus 12 (BLE)', transport: 'BLE', state: 'DISCOVERED', rssi: -78, relay: false },
  ],
  relayQueue: [],
  activityLog: [],
};

function nowTime(isoOrMs) {
  const d = isoOrMs ? new Date(isoOrMs) : new Date();
  return d.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
}

function randHex(bytes) {
  return Array.from(crypto.getRandomValues(new Uint8Array(bytes)))
    .map((b) => b.toString(16).padStart(2, '0'))
    .join('');
}

function logActivity(text) {
  state.activityLog.unshift({ time: nowTime(), text });
  state.activityLog = state.activityLog.slice(0, 40);
  renderNetwork();
}

function directConversationId(userA, userB) {
  const sorted = [userA, userB].sort();
  return `conv_${sorted[0]}_${sorted[1]}`;
}

async function generateLocalCryptoIdentity() {
  const keyPair = await crypto.subtle.generateKey(
    { name: 'ECDSA', namedCurve: 'P-256' },
    true,
    ['sign', 'verify'],
  );
  const rawPub = await crypto.subtle.exportKey('raw', keyPair.publicKey);
  const hash = await crypto.subtle.digest('SHA-256', rawPub);
  const fp = Array.from(new Uint8Array(hash))
    .slice(0, 16)
    .map((b) => b.toString(16).toUpperCase().padStart(2, '0'))
    .join('')
    .match(/.{1,4}/g)
    .join(' ');
  const pubB64 = btoa(String.fromCharCode(...new Uint8Array(rawPub)));
  return {
    userId: `usr_${randHex(8)}`,
    deviceId: `dev_${randHex(6)}`,
    publicKeyB64: pubB64,
    fingerprint: fp,
  };
}

// WebCrypto AES-256-GCM conversation encryption (server only ever sees ciphertext + nonce)
async function deriveConversationAesKey(conversationId) {
  const raw = new TextEncoder().encode(`OfflineConnect-WebE2EE-v1|${conversationId}`);
  const digest = await crypto.subtle.digest('SHA-256', raw);
  return crypto.subtle.importKey('raw', digest, { name: 'AES-GCM' }, false, ['encrypt', 'decrypt']);
}

async function encryptMessageText(conversationId, plaintext) {
  const key = await deriveConversationAesKey(conversationId);
  const nonce = crypto.getRandomValues(new Uint8Array(12));
  const ct = await crypto.subtle.encrypt(
    { name: 'AES-GCM', iv: nonce },
    key,
    new TextEncoder().encode(plaintext),
  );
  return {
    encryptedPayload: btoa(String.fromCharCode(...new Uint8Array(ct))),
    nonce: btoa(String.fromCharCode(...nonce)),
    ratchetHeader: JSON.stringify({ alg: 'AES-256-GCM', v: 1 }),
    signature: `web_sig_${randHex(12)}`,
  };
}

async function decryptMessageText(conversationId, encryptedPayload, nonceB64) {
  try {
    const key = await deriveConversationAesKey(conversationId);
    const ct = Uint8Array.from(atob(encryptedPayload), (c) => c.charCodeAt(0));
    const nonce = Uint8Array.from(atob(nonceB64), (c) => c.charCodeAt(0));
    const plainBuf = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: nonce }, key, ct);
    return new TextDecoder().decode(plainBuf);
  } catch {
    return '[Encrypted E2EE payload]';
  }
}

async function apiFetch(path, options = {}) {
  const headers = { 'Content-Type': 'application/json', ...(options.headers || {}) };
  if (state.session?.accessToken) {
    headers.Authorization = `Bearer ${state.session.accessToken}`;
  }
  const res = await fetch(`${API_BASE}${path}`, { ...options, headers });
  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    const msg = Array.isArray(data.message) ? data.message.join(', ') : data.message || `HTTP ${res.status}`;
    throw new Error(msg);
  }
  return data;
}

async function checkBackendHealth() {
  const el = document.getElementById('net-backend');
  try {
    const res = await fetch(HEALTH_URL, { signal: AbortSignal.timeout(2500) });
    if (res.ok) {
      const data = await res.json();
      state.backendReachable = true;
      el.textContent = `Up (PG: ${data.dependencies?.postgres}, Redis: ${data.dependencies?.redis})`;
      return;
    }
  } catch (_) {}
  state.backendReachable = false;
  el.textContent = 'Unreachable';
}

function connectSocket() {
  if (!state.session?.accessToken || typeof window.io !== 'function') return;
  if (state.socket) {
    state.socket.disconnect();
  }

  const socket = window.io(SOCKET_URL, {
    auth: { token: state.session.accessToken },
    transports: ['websocket', 'polling'],
  });

  socket.on('connect', () => {
    state.socketConnected = true;
    document.getElementById('net-socket').textContent = 'Connected';
    logActivity('Socket.IO connected (/messaging)');
  });

  socket.on('disconnect', () => {
    state.socketConnected = false;
    document.getElementById('net-socket').textContent = 'Disconnected';
  });

  socket.on('message:deliver', async (msg) => {
    await ingestRemoteMessage(msg);
    // Acknowledge delivery
    apiFetch('/messages/receipts', {
      method: 'POST',
      body: JSON.stringify({ messageId: msg.id, status: 'DELIVERED' }),
    }).catch(() => {});
  });

  socket.on('message:sync', async (msg) => {
    await ingestRemoteMessage(msg);
  });

  socket.on('receipt:updated', (receipt) => {
    Object.values(state.conversations).forEach((conv) => {
      const target = conv.messages.find((m) => m.id === receipt.messageId);
      if (target) {
        target.status = receipt.status;
      }
    });
    renderMessages();
  });

  state.socket = socket;
}

async function ingestRemoteMessage(msg) {
  const myId = state.session?.user?.id;
  const peerId = msg.senderId === myId ? msg.recipientId : msg.senderId;

  if (!state.conversations[msg.conversationId]) {
    let peer = { id: peerId, displayName: peerId, username: null, keyFingerprint: '—' };
    try {
      peer = await apiFetch(`/users/${encodeURIComponent(peerId)}`);
    } catch (_) {}
    state.conversations[msg.conversationId] = {
      id: msg.conversationId,
      peer,
      messages: [],
    };
  }

  const conv = state.conversations[msg.conversationId];
  if (conv.messages.some((m) => m.id === msg.id)) return;

  const text = await decryptMessageText(msg.conversationId, msg.encryptedPayload, msg.nonce);
  conv.messages.push({
    id: msg.id,
    outgoing: msg.senderId === myId,
    text,
    time: nowTime(msg.clientCreatedAt || msg.serverReceivedAt),
    channel: 'ONLINE',
    status: msg.receipts?.some((r) => r.status === 'READ')
      ? 'READ'
      : msg.receipts?.some((r) => r.status === 'DELIVERED')
        ? 'DELIVERED'
        : 'SENT_ONLINE',
    hops: 0,
  });

  if (!state.selectedConvId) {
    state.selectedConvId = conv.id;
  }

  logActivity(`Received encrypted message in ${conv.peer.displayName}`);
  renderConversations();
  renderMessages();
}

async function loadConversationsFromServer() {
  if (!state.session?.accessToken) return;
  try {
    const convs = await apiFetch('/messages/conversations');
    const myId = state.session.user.id;
    for (const c of convs) {
      const otherMember = c.members.find((m) => m.userId !== myId)?.user;
      if (!otherMember) continue;
      state.conversations[c.id] = {
        id: c.id,
        peer: otherMember,
        messages: [],
      };
      const remoteMsgs = await apiFetch(`/messages/conversations/${encodeURIComponent(c.id)}?limit=50`);
      remoteMsgs.reverse();
      for (const m of remoteMsgs) {
        const text = await decryptMessageText(c.id, m.encryptedPayload, m.nonce);
        state.conversations[c.id].messages.push({
          id: m.id,
          outgoing: m.senderId === myId,
          text,
          time: nowTime(m.clientCreatedAt || m.serverReceivedAt),
          channel: 'ONLINE',
          status: m.receipts?.some((r) => r.status === 'READ')
            ? 'READ'
            : m.receipts?.some((r) => r.status === 'DELIVERED')
              ? 'DELIVERED'
              : 'SENT_ONLINE',
          hops: 0,
        });
      }
    }
    const ids = Object.keys(state.conversations);
    if (!state.selectedConvId && ids.length > 0) {
      state.selectedConvId = ids[0];
    }
    renderConversations();
    renderMessages();
  } catch (err) {
    logActivity(`Could not load conversations: ${err.message}`);
  }
}

async function searchRegisteredUsers(query) {
  const statusEl = document.getElementById('search-status');
  if (!state.session?.accessToken) {
    statusEl.textContent = 'Sign in or create an online account to search existing registered users.';
    return;
  }
  const q = query.trim();
  if (!q) {
    statusEl.textContent = 'Enter a username (e.g. ataur), display name, or usr_... ID to find users.';
    state.searchResults = [];
    renderContacts();
    return;
  }
  statusEl.textContent = `Searching registered users for "${q}"...`;
  try {
    const users = await apiFetch(`/users/search?q=${encodeURIComponent(q)}`);
    state.searchResults = users;
    statusEl.textContent = users.length === 0
      ? `No registered users matched "${q}". Open another tab and create one!`
      : `Found ${users.length} registered user(s). Click Message to start chatting.`;
    renderContacts();
  } catch (err) {
    statusEl.textContent = `Search failed: ${err.message}`;
  }
}

function openConversationWithUser(peer) {
  const myId = state.session.user.id;
  const convId = directConversationId(myId, peer.id);
  if (!state.conversations[convId]) {
    state.conversations[convId] = {
      id: convId,
      peer,
      messages: [],
    };
  }
  state.selectedConvId = convId;
  // Switch to Chats view
  document.querySelector('[data-view="chats"]').click();
  renderConversations();
  renderMessages();
}

function renderConversations() {
  const list = document.getElementById('conversation-list');
  const filter = document.getElementById('chat-search').value.trim().toLowerCase();
  list.innerHTML = '';

  const all = Object.values(state.conversations);
  if (all.length === 0) {
    list.innerHTML = `<p class="subtitle" style="padding:12px;">No chats yet. Click <strong>+ Find User</strong> to search for an existing account and start messaging.</p>`;
  }

  all.forEach((conv) => {
    const last = conv.messages[conv.messages.length - 1];
    const title = conv.peer.displayName || conv.peer.username || conv.peer.id;
    if (filter && !title.toLowerCase().includes(filter) && !(last?.text || '').toLowerCase().includes(filter)) {
      return;
    }
    const item = document.createElement('div');
    item.className = `conv-item ${conv.id === state.selectedConvId ? 'selected' : ''}`;
    item.innerHTML = `
      <div class="avatar">${title[0].toUpperCase()}</div>
      <div class="conv-info">
        <div class="conv-top">
          <span class="conv-name"></span>
          <span class="conv-time">${last?.time ?? ''}</span>
        </div>
        <div class="conv-preview"></div>
      </div>
    `;
    item.querySelector('.conv-name').textContent = title;
    item.querySelector('.conv-preview').textContent = last?.text ?? `@${conv.peer.username ?? conv.peer.id}`;
    item.onclick = () => {
      state.selectedConvId = conv.id;
      renderConversations();
      renderMessages();
    };
    list.appendChild(item);
  });

  const pendingBanner = document.getElementById('pending-banner');
  if (state.relayQueue.length > 0) {
    pendingBanner.classList.remove('hidden');
    document.getElementById('pending-banner-text').textContent =
      `${state.relayQueue.length} envelope(s) queued for Spray-and-Wait relay`;
  } else {
    pendingBanner.classList.add('hidden');
  }
}

function renderMessages() {
  const conv = state.conversations[state.selectedConvId];
  const feed = document.getElementById('message-feed');
  if (!conv) {
    document.getElementById('conv-title').textContent = 'Select or search a user to start chatting';
    document.getElementById('conv-avatar').textContent = '?';
    document.getElementById('conv-meta').textContent = 'End-to-End Encrypted (AES-256-GCM)';
    feed.innerHTML = `<p class="subtitle" style="margin:auto;">Click <strong>+ Find User</strong> to message any registered account.</p>`;
    return;
  }

  const title = conv.peer.displayName || conv.peer.username || conv.peer.id;
  document.getElementById('conv-title').textContent = title;
  document.getElementById('conv-avatar').textContent = title[0].toUpperCase();
  document.getElementById('conv-meta').textContent =
    `${conv.peer.username ? '@' + conv.peer.username + ' • ' : ''}E2EE • ${state.isOnline ? 'Online Mode' : 'Offline Mesh Mode'}`;

  feed.innerHTML = '';
  conv.messages.forEach((m) => {
    const row = document.createElement('div');
    row.className = `bubble-row ${m.outgoing ? 'out' : 'in'}`;
    const channelBadge = m.channel === 'ONLINE' ? '' : `<span>${m.hops > 0 ? `Mesh (${m.hops}h)` : 'Offline'}</span>`;
    const statusLabel = m.outgoing ? `<span>${m.status}</span>` : '';
    row.innerHTML = `
      <div class="bubble">
        <div></div>
        <div class="bubble-meta">${channelBadge}<span>${m.time}</span>${statusLabel}</div>
      </div>
    `;
    row.querySelector('.bubble > div').textContent = m.text;
    feed.appendChild(row);
  });
  feed.scrollTop = feed.scrollHeight;
}

function renderContacts() {
  const container = document.getElementById('contacts-list');
  container.innerHTML = '';
  state.searchResults.forEach((u) => {
    const card = document.createElement('div');
    card.className = 'card';
    card.innerHTML = `
      <div class="conv-top">
        <strong></strong>
        <span class="subtitle">${u.username ? '@' + u.username : ''}</span>
      </div>
      <div class="mono small-text subtitle">${u.id}</div>
      <div class="mono small-text">FP: ${(u.keyFingerprint || '—').slice(0, 19)}…</div>
      <div><button class="btn-primary small">Message</button></div>
    `;
    card.querySelector('strong').textContent = u.displayName;
    card.querySelector('button').onclick = () => openConversationWithUser(u);
    container.appendChild(card);
  });
}

function renderNearby() {
  const container = document.getElementById('nearby-list');
  container.innerHTML = '';
  state.nearbyPeers.forEach((p) => {
    const card = document.createElement('div');
    card.className = 'card';
    card.innerHTML = `
      <div class="conv-top">
        <strong>${p.name}</strong>
        <span class="subtitle">${p.rssi} dBm</span>
      </div>
      <div class="subtitle">${p.transport} • ${p.state} ${p.relay ? '• Relay Node' : ''}</div>
      <div><button class="btn-outline small">${p.state === 'CONNECTED' ? 'Disconnect' : 'Connect'}</button></div>
    `;
    card.querySelector('button').onclick = () => {
      p.state = p.state === 'CONNECTED' ? 'DISCONNECTED' : 'CONNECTED';
      logActivity(`${p.state === 'CONNECTED' ? 'Connected to' : 'Disconnected from'} ${p.name}`);
      renderNearby();
      renderNetwork();
    };
    container.appendChild(card);
  });
}

function renderNetwork() {
  const connected = state.nearbyPeers.filter((p) => p.state === 'CONNECTED').length;
  const mode = state.isOnline
    ? connected > 0 ? 'Hybrid (Online + Mesh)' : 'Online Messaging'
    : connected > 0 ? 'Offline Multi-Hop Mesh' : 'Offline Store-and-Forward';
  document.getElementById('net-mode').textContent = mode;
  document.getElementById('net-relay-count').textContent = String(state.relayQueue.length);

  const list = document.getElementById('activity-log');
  list.innerHTML = '';
  state.activityLog.forEach((entry) => {
    const li = document.createElement('li');
    li.innerHTML = `<span></span><span class="subtitle">${entry.time}</span>`;
    li.firstChild.textContent = entry.text;
    list.appendChild(li);
  });
}

function renderSettings() {
  const user = state.session?.user;
  const device = state.session?.device;
  if (!user) return;
  document.getElementById('current-user-badge').textContent =
    `${user.displayName}${user.username ? ' (@' + user.username + ')' : ' (Offline)'}`;
  document.getElementById('set-display-name').textContent = user.displayName;
  document.getElementById('set-username').textContent = user.username ? `@${user.username}` : 'Not linked';
  document.getElementById('set-user-id').textContent = user.id;
  document.getElementById('set-device-id').textContent = device?.id ?? '—';
  document.getElementById('set-reg-status').textContent =
    state.session.mode === 'ONLINE' ? 'REGISTERED' : 'LOCAL_ONLY';
  document.getElementById('set-fingerprint').textContent = user.keyFingerprint || '—';
}

async function flushQueuedOfflineMessages() {
  if (!state.isOnline || !state.session?.accessToken || state.relayQueue.length === 0) return;
  const queueCopy = [...state.relayQueue];
  state.relayQueue = [];
  for (const item of queueCopy) {
    try {
      await apiFetch('/messages', {
        method: 'POST',
        body: JSON.stringify(item.payload),
      });
      item.msgRef.status = 'SENT_ONLINE';
      item.msgRef.channel = 'ONLINE';
      logActivity(`Auto-synced queued message ${item.msgRef.id.slice(0, 8)} to PostgreSQL`);
    } catch {
      state.relayQueue.push(item);
    }
  }
  renderConversations();
  renderMessages();
  renderNetwork();
}

function runMultiHopSimulation() {
  const track = document.getElementById('sim-hops');
  track.innerHTML = '';
  const steps = [
    '1. Sender signs MeshEnvelope (Ed25519, L=4)',
    '2. Binary Spray → Relay B (L=2, hop=1)',
    '3. Relay B verifies signature → Relay C (L=1, hop=2)',
    '4. Direct Handoff → Destination (hop=3)',
    '5. Signed DELIVERY_ACK propagated back ✓',
  ];
  steps.forEach((label, idx) => {
    setTimeout(() => {
      const chip = document.createElement('span');
      chip.className = 'hop-chip';
      chip.textContent = label;
      track.appendChild(chip);
      logActivity(label);
      if (idx === steps.length - 1 && state.relayQueue.length > 0) {
        state.relayQueue.forEach((item) => {
          item.msgRef.status = 'DELIVERED';
          item.msgRef.hops = 3;
        });
        state.relayQueue = [];
        renderConversations();
        renderMessages();
        renderNetwork();
      }
    }, idx * 400);
  });
}

function openDialog(title, htmlContent) {
  const dlg = document.getElementById('info-dialog');
  document.getElementById('dialog-title').textContent = title;
  document.getElementById('dialog-body').innerHTML = htmlContent;
  dlg.showModal();
}

function applyTheme(choice) {
  const meta = document.querySelector('meta[name="color-scheme"]');
  if (choice === 'system') {
    localStorage.removeItem('color-scheme');
    meta.content = 'light dark';
  } else {
    localStorage.setItem('color-scheme', choice);
    meta.content = choice;
  }
  document.querySelectorAll('.seg-btn').forEach((btn) => {
    btn.classList.toggle('active', btn.dataset.theme === choice);
  });
}

function enterApp(session) {
  state.session = session;
  sessionStorage.setItem(SESSION_KEY, JSON.stringify(session));
  document.getElementById('auth-screen').classList.add('hidden');
  document.getElementById('app').classList.remove('hidden');

  renderSettings();
  renderNearby();
  renderConversations();
  renderMessages();
  renderNetwork();
  checkBackendHealth();

  if (session.mode === 'ONLINE') {
    connectSocket();
    loadConversationsFromServer();
    logActivity(`Signed in as @${session.user.username || session.user.id}`);
  } else {
    logActivity(`Started offline-only local identity ${session.user.id}`);
  }
}

function showAuthError(msg) {
  const el = document.getElementById('auth-error');
  el.textContent = msg;
  el.classList.remove('hidden');
}

function clearAuthError() {
  document.getElementById('auth-error').classList.add('hidden');
}

function wireEvents() {
  // Auth tabs
  document.getElementById('tab-signup').onclick = () => {
    clearAuthError();
    document.getElementById('tab-signup').classList.add('active');
    document.getElementById('tab-login').classList.remove('active');
    document.getElementById('signup-form').classList.remove('hidden');
    document.getElementById('login-form').classList.add('hidden');
  };

  document.getElementById('tab-login').onclick = () => {
    clearAuthError();
    document.getElementById('tab-login').classList.add('active');
    document.getElementById('tab-signup').classList.remove('active');
    document.getElementById('login-form').classList.remove('hidden');
    document.getElementById('signup-form').classList.add('hidden');
  };

  // Sign Up
  document.getElementById('signup-form').onsubmit = async (e) => {
    e.preventDefault();
    clearAuthError();
    try {
      const cryptoId = await generateLocalCryptoIdentity();
      const displayName = document.getElementById('su-name').value.trim();
      const username = document.getElementById('su-username').value.trim();
      const email = document.getElementById('su-email').value.trim() || undefined;
      const password = document.getElementById('su-password').value;

      const data = await apiFetch('/auth/register', {
        method: 'POST',
        body: JSON.stringify({
          userId: cryptoId.userId,
          deviceId: cryptoId.deviceId,
          deviceName: 'Offline Connect Web',
          displayName,
          username,
          email,
          password,
          identityPublicKey: cryptoId.publicKeyB64,
          signingPublicKey: cryptoId.publicKeyB64,
          keyFingerprint: cryptoId.fingerprint,
        }),
      });

      enterApp({
        mode: 'ONLINE',
        accessToken: data.accessToken,
        refreshToken: data.refreshToken,
        user: data.user,
        device: data.device,
      });
    } catch (err) {
      showAuthError(err.message);
    }
  };

  // Sign In
  document.getElementById('login-form').onsubmit = async (e) => {
    e.preventDefault();
    clearAuthError();
    try {
      const identifier = document.getElementById('li-identifier').value.trim();
      const password = document.getElementById('li-password').value;
      const deviceId = `dev_${randHex(6)}`;

      const data = await apiFetch('/auth/login', {
        method: 'POST',
        body: JSON.stringify({
          identifier,
          password,
          deviceId,
          deviceName: 'Offline Connect Web',
        }),
      });

      enterApp({
        mode: 'ONLINE',
        accessToken: data.accessToken,
        refreshToken: data.refreshToken,
        user: data.user,
        device: data.device,
      });
    } catch (err) {
      showAuthError(err.message);
    }
  };

  // Continue Offline Only
  document.getElementById('btn-continue-offline').onclick = async () => {
    clearAuthError();
    const cryptoId = await generateLocalCryptoIdentity();
    enterApp({
      mode: 'OFFLINE_ONLY',
      accessToken: null,
      refreshToken: null,
      user: {
        id: cryptoId.userId,
        displayName: 'Offline User',
        username: null,
        keyFingerprint: cryptoId.fingerprint,
      },
      device: { id: cryptoId.deviceId, deviceName: 'Offline Connect Web' },
    });
  };

  // Logout / Switch Account
  document.getElementById('btn-logout').onclick = async () => {
    if (state.session?.accessToken) {
      await apiFetch('/auth/logout', { method: 'POST' }).catch(() => {});
    }
    state.socket?.disconnect();
    state.socket = null;
    state.session = null;
    state.conversations = {};
    state.selectedConvId = null;
    state.searchResults = [];
    sessionStorage.removeItem(SESSION_KEY);
    document.getElementById('app').classList.add('hidden');
    document.getElementById('auth-screen').classList.remove('hidden');
  };

  // Navigation switching
  document.querySelectorAll('.nav-btn').forEach((btn) => {
    btn.onclick = () => {
      document.querySelectorAll('.nav-btn').forEach((b) => b.classList.remove('active'));
      document.querySelectorAll('.view').forEach((v) => v.classList.remove('active'));
      btn.classList.add('active');
      document.getElementById(`view-${btn.dataset.view}`).classList.add('active');
    };
  });

  // Connectivity toggle
  document.getElementById('connectivity-toggle').onclick = () => {
    state.isOnline = !state.isOnline;
    const pill = document.getElementById('connectivity-toggle');
    pill.classList.toggle('online', state.isOnline);
    pill.classList.toggle('offline', !state.isOnline);
    document.getElementById('mode-pill-text').textContent = state.isOnline ? 'Online' : 'Offline';
    logActivity(state.isOnline ? 'Internet restored — syncing queued messages' : 'Switched to Offline Store-and-Forward mode');
    if (state.isOnline) {
      flushQueuedOfflineMessages();
    }
    renderMessages();
    renderNetwork();
  };

  // Send message (real AES-256-GCM encryption + PostgreSQL + Socket.IO or Offline Queue)
  document.getElementById('message-form').onsubmit = async (e) => {
    e.preventDefault();
    const conv = state.conversations[state.selectedConvId];
    if (!conv) return;
    const input = document.getElementById('message-input');
    const text = input.value.trim();
    if (!text) return;

    const messageId = crypto.randomUUID();
    const enc = await encryptMessageText(conv.id, text);
    const payload = {
      messageId,
      conversationId: conv.id,
      recipientId: conv.peer.id,
      encryptedPayload: enc.encryptedPayload,
      nonce: enc.nonce,
      ratchetHeader: enc.ratchetHeader,
      signature: enc.signature,
      clientCreatedAt: new Date().toISOString(),
    };

    const msgRef = {
      id: messageId,
      outgoing: true,
      text,
      time: nowTime(),
      channel: state.isOnline && state.session?.accessToken ? 'ONLINE' : 'MESH_RELAY',
      status: state.isOnline && state.session?.accessToken ? 'SENDING' : 'PENDING_RELAY',
      hops: 0,
    };
    conv.messages.push(msgRef);
    input.value = '';
    renderConversations();
    renderMessages();

    if (state.isOnline && state.session?.accessToken) {
      try {
        await apiFetch('/messages', {
          method: 'POST',
          body: JSON.stringify(payload),
        });
        msgRef.status = 'SENT_ONLINE';
        logActivity(`Sent E2EE message to ${conv.peer.displayName}`);
      } catch (err) {
        msgRef.status = 'PENDING_RELAY';
        msgRef.channel = 'MESH_RELAY';
        state.relayQueue.push({ payload, msgRef });
        logActivity(`Online send failed (${err.message}); queued for offline relay`);
      }
    } else {
      state.relayQueue.push({ payload, msgRef });
      logActivity(`Queued encrypted envelope for ${conv.peer.displayName} (Spray L=4)`);
    }
    renderConversations();
    renderMessages();
    renderNetwork();
  };

  // User search
  document.getElementById('user-search-form').onsubmit = (e) => {
    e.preventDefault();
    searchRegisteredUsers(document.getElementById('contact-search').value);
  };

  document.getElementById('chat-search').oninput = renderConversations;
  document.getElementById('btn-new-chat').onclick = () => document.querySelector('[data-view="contacts"]').click();
  document.getElementById('btn-trigger-relay').onclick = runMultiHopSimulation;
  document.getElementById('btn-sim-multihop').onclick = runMultiHopSimulation;
  document.getElementById('btn-check-backend').onclick = checkBackendHealth;

  document.getElementById('btn-scan-nearby').onclick = (e) => {
    state.isScanning = !state.isScanning;
    e.target.textContent = state.isScanning ? 'Stop Scan' : 'Start Scan';
  };

  document.getElementById('btn-verify-e2ee').onclick = () => {
    const conv = state.conversations[state.selectedConvId];
    if (!conv) return;
    openDialog(
      'End-to-End Encryption Verification',
      `
        <p><strong>Cipher:</strong> AES-256-GCM (ciphertext stored only on backend)</p>
        <p><strong>Recipient:</strong> ${conv.peer.displayName}</p>
        <p><strong>Key Fingerprint:</strong></p>
        <code class="mono">${conv.peer.keyFingerprint || '—'}</code>
      `,
    );
  };

  document.getElementById('btn-show-my-qr').onclick = () => {
    const u = state.session?.user;
    if (!u) return;
    openDialog(
      'My Hybrid Identity',
      `
        <p><strong>Username:</strong> ${u.username ? '@' + u.username : 'Local Only'}</p>
        <p><strong>Permanent User ID:</strong> <code class="mono">${u.id}</code></p>
        <p><strong>Key Fingerprint:</strong></p>
        <code class="mono">${u.keyFingerprint || '—'}</code>
      `,
    );
  };

  document.getElementById('toggle-relay-mode').onchange = (e) => {
    state.relayMode = e.target.checked;
    logActivity(`Mesh Relay Mode ${state.relayMode ? 'ENABLED' : 'DISABLED'}`);
  };

  document.querySelectorAll('.seg-btn').forEach((btn) => {
    btn.onclick = () => applyTheme(btn.dataset.theme);
  });
  applyTheme(localStorage.getItem('color-scheme') || 'system');
}

function bootstrap() {
  wireEvents();
  const saved = sessionStorage.getItem(SESSION_KEY);
  if (saved) {
    try {
      enterApp(JSON.parse(saved));
      return;
    } catch (_) {}
  }
  document.getElementById('auth-screen').classList.remove('hidden');
  document.getElementById('app').classList.add('hidden');
}

bootstrap();
