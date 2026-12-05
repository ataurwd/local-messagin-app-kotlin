const API_BASE = 'http://localhost:3000/api/v1';
const HEALTH_URL = 'http://localhost:3000/health';

const state = {
  isOnline: true,
  backendReachable: false,
  relayMode: true,
  isScanning: false,
  selectedConvId: 'conv_alice',
  identity: null,
  contacts: [
    {
      userId: 'usr_a19f4c20b81e7d31',
      displayName: 'Alice Rahman',
      username: 'alice',
      verified: true,
      fingerprint: '8A3F 19C2 4D0E 77B1 5E2A 9104 C8D3 6F12',
    },
    {
      userId: 'usr_b48e11a93c02f509',
      displayName: 'Bilal Mesh Relay',
      username: 'bilal_relay',
      verified: true,
      fingerprint: '4C91 D208 7A1E 33F0 9B62 118A E5C4 2D99',
    },
    {
      userId: 'usr_c72d88f10a44e210',
      displayName: 'Nadia Karim',
      username: 'nadia',
      verified: false,
      fingerprint: 'F102 6B44 9E81 C03A 27D5 881F 4A90 12EC',
    },
  ],
  conversations: {
    conv_alice: {
      id: 'conv_alice',
      peerId: 'usr_a19f4c20b81e7d31',
      title: 'Alice Rahman',
      messages: [
        {
          id: 'm1',
          outgoing: false,
          text: 'Hey! Offline Connect E2EE session verified via QR fingerprint.',
          time: '17:20',
          channel: 'ONLINE',
          status: 'READ',
          hops: 0,
        },
        {
          id: 'm2',
          outgoing: true,
          text: 'Awesome — try toggling Offline mode in the bottom-left pill to test Store-and-Forward mesh relay!',
          time: '17:21',
          channel: 'ONLINE',
          status: 'DELIVERED',
          hops: 0,
        },
      ],
    },
    conv_bilal: {
      id: 'conv_bilal',
      peerId: 'usr_b48e11a93c02f509',
      title: 'Bilal Mesh Relay',
      messages: [
        {
          id: 'm3',
          outgoing: false,
          text: 'Relay node active (Spray-and-Wait L=4, Max Hops=6). Ready to carry encrypted envelopes.',
          time: '17:15',
          channel: 'NEARBY_DIRECT',
          status: 'READ',
          hops: 1,
        },
      ],
    },
    conv_nadia: {
      id: 'conv_nadia',
      peerId: 'usr_c72d88f10a44e210',
      title: 'Nadia Karim',
      messages: [],
    },
  },
  nearbyPeers: [
    { id: 'peer_1', name: 'Pixel 9 (Bilal)', transport: 'NEARBY_CONNECTIONS', state: 'CONNECTED', rssi: -52, relay: true },
    { id: 'peer_2', name: 'Galaxy S24 (Relay C)', transport: 'WIFI_DIRECT', state: 'CONNECTED', rssi: -64, relay: true },
    { id: 'peer_3', name: 'OnePlus 12 (Nadia)', transport: 'BLE', state: 'DISCOVERED', rssi: -78, relay: false },
  ],
  relayQueue: [],
  activityLog: [
    { time: nowTime(), text: 'Local Hybrid Identity initialized with WebCrypto SHA-256 fingerprint' },
  ],
};

function nowTime() {
  return new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
}

function logActivity(text) {
  state.activityLog.unshift({ time: nowTime(), text });
  state.activityLog = state.activityLog.slice(0, 30);
  renderNetwork();
}

async function initIdentity() {
  const saved = localStorage.getItem('offline_connect_identity');
  if (saved) {
    state.identity = JSON.parse(saved);
    return;
  }
  const randHex = (n) =>
    Array.from(crypto.getRandomValues(new Uint8Array(n)))
      .map((b) => b.toString(16).padStart(2, '0'))
      .join('');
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

  state.identity = {
    userId: `usr_${randHex(8)}`,
    deviceId: `dev_${randHex(6)}`,
    displayName: 'Ataur Rahman',
    username: null,
    registrationStatus: 'LOCAL_ONLY',
    publicKeyB64: btoa(String.fromCharCode(...new Uint8Array(rawPub))),
    fingerprint: fp,
  };
  localStorage.setItem('offline_connect_identity', JSON.stringify(state.identity));
}

async function checkBackendHealth() {
  const el = document.getElementById('net-backend');
  try {
    const res = await fetch(HEALTH_URL, { signal: AbortSignal.timeout(2500) });
    if (res.ok) {
      const data = await res.json();
      state.backendReachable = true;
      el.textContent = `Online (${data.status})`;
      logActivity(`Backend health check OK (${data.dependencies?.postgres ?? 'ready'})`);
      return;
    }
  } catch (_) {}
  state.backendReachable = false;
  el.textContent = 'Offline / Local Mode';
}

function renderConversations() {
  const list = document.getElementById('conversation-list');
  const filter = document.getElementById('chat-search').value.trim().toLowerCase();
  list.innerHTML = '';

  Object.values(state.conversations).forEach((conv) => {
    const last = conv.messages[conv.messages.length - 1];
    if (filter && !conv.title.toLowerCase().includes(filter) && !(last?.text || '').toLowerCase().includes(filter)) {
      return;
    }
    const item = document.createElement('div');
    item.className = `conv-item ${conv.id === state.selectedConvId ? 'selected' : ''}`;
    item.innerHTML = `
      <div class="avatar">${conv.title[0]}</div>
      <div class="conv-info">
        <div class="conv-top">
          <span class="conv-name">${conv.title}</span>
          <span class="conv-time">${last?.time ?? ''}</span>
        </div>
        <div class="conv-preview">${last?.text ?? 'End-to-end encrypted chat'}</div>
      </div>
    `;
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
  if (!conv) return;
  document.getElementById('conv-title').textContent = conv.title;
  document.getElementById('conv-avatar').textContent = conv.title[0];
  const contact = state.contacts.find((c) => c.userId === conv.peerId);
  document.getElementById('conv-meta').textContent =
    `E2EE • ${contact?.verified ? 'QR Verified' : 'Unverified'} • ${state.isOnline ? 'Online Mode' : 'Offline Mesh Mode'}`;

  const feed = document.getElementById('message-feed');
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
  const q = document.getElementById('contact-search').value.trim().toLowerCase();
  container.innerHTML = '';
  state.contacts
    .filter((c) => !q || c.displayName.toLowerCase().includes(q) || c.userId.includes(q) || (c.username || '').includes(q))
    .forEach((c) => {
      const card = document.createElement('div');
      card.className = 'card';
      card.innerHTML = `
        <div class="conv-top">
          <strong>${c.displayName} ${c.verified ? '✅' : ''}</strong>
          <span class="subtitle">@${c.username ?? 'local'}</span>
        </div>
        <div class="mono small-text subtitle">${c.userId}</div>
        <div class="mono small-text">FP: ${c.fingerprint.slice(0, 19)}…</div>
      `;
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
      <div>
        <button class="btn-outline small">${p.state === 'CONNECTED' ? 'Disconnect' : 'Connect'}</button>
      </div>
    `;
    card.querySelector('button').onclick = () => {
      p.state = p.state === 'CONNECTED' ? 'DISCONNECTED' : 'CONNECTED';
      logActivity(`${p.state === 'CONNECTED' ? 'Connected to' : 'Disconnected from'} ${p.name} (${p.transport})`);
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
  document.getElementById('net-peers').textContent = `${connected} / ${state.nearbyPeers.length}`;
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
  if (!state.identity) return;
  document.getElementById('set-display-name').textContent = state.identity.displayName;
  document.getElementById('set-user-id').textContent = state.identity.userId;
  document.getElementById('set-device-id').textContent = state.identity.deviceId;
  document.getElementById('set-reg-status').textContent = state.identity.registrationStatus;
  document.getElementById('set-fingerprint').textContent = state.identity.fingerprint;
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
        state.relayQueue.forEach((msg) => {
          msg.status = 'DELIVERED';
          msg.hops = 3;
        });
        state.relayQueue = [];
        renderConversations();
        renderMessages();
        renderNetwork();
      }
    }, idx * 450);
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

async function bootstrap() {
  await initIdentity();

  // Navigation switching
  document.querySelectorAll('.nav-btn').forEach((btn) => {
    btn.onclick = () => {
      document.querySelectorAll('.nav-btn').forEach((b) => b.classList.remove('active'));
      document.querySelectorAll('.view').forEach((v) => v.classList.remove('active'));
      btn.classList.add('active');
      document.getElementById(`view-${btn.dataset.view}`).classList.add('active');
    };
  });

  // Connectivity mode simulator toggle
  document.getElementById('connectivity-toggle').onclick = () => {
    state.isOnline = !state.isOnline;
    const pill = document.getElementById('connectivity-toggle');
    pill.classList.toggle('online', state.isOnline);
    pill.classList.toggle('offline', !state.isOnline);
    document.getElementById('mode-pill-text').textContent = state.isOnline ? 'Online' : 'Offline';
    logActivity(state.isOnline ? 'Internet restored — hybrid sync active' : 'Switched to Offline Store-and-Forward Mesh mode');

    if (state.isOnline && state.relayQueue.length > 0) {
      state.relayQueue.forEach((m) => {
        m.status = 'SENT_ONLINE';
        m.channel = 'ONLINE';
      });
      state.relayQueue = [];
      logActivity('Auto-synced queued offline messages to backend');
    }
    renderConversations();
    renderMessages();
    renderNetwork();
  };

  // Send E2EE message
  document.getElementById('message-form').onsubmit = (e) => {
    e.preventDefault();
    const input = document.getElementById('message-input');
    const text = input.value.trim();
    if (!text) return;
    const conv = state.conversations[state.selectedConvId];
    const msg = {
      id: `msg_${Date.now()}`,
      outgoing: true,
      text,
      time: nowTime(),
      channel: state.isOnline ? 'ONLINE' : 'MESH_RELAY',
      status: state.isOnline ? 'SENT_ONLINE' : 'PENDING_RELAY',
      hops: 0,
    };
    conv.messages.push(msg);
    if (!state.isOnline) {
      state.relayQueue.push(msg);
      logActivity(`Enqueued encrypted envelope for ${conv.title} (Spray L=4)`);
    } else {
      logActivity(`Sent E2EE message to ${conv.title} over Online channel`);
    }
    input.value = '';
    renderConversations();
    renderMessages();
    renderNetwork();
  };

  document.getElementById('chat-search').oninput = renderConversations;
  document.getElementById('contact-search').oninput = renderContacts;
  document.getElementById('btn-trigger-relay').onclick = runMultiHopSimulation;
  document.getElementById('btn-sim-multihop').onclick = runMultiHopSimulation;
  document.getElementById('btn-check-backend').onclick = checkBackendHealth;

  document.getElementById('btn-scan-nearby').onclick = (e) => {
    state.isScanning = !state.isScanning;
    e.target.textContent = state.isScanning ? 'Stop Scan' : 'Start Scan';
    logActivity(state.isScanning ? 'Scanning Nearby Connections, Wi-Fi Direct & BLE...' : 'Stopped nearby scan');
  };

  document.getElementById('btn-verify-e2ee').onclick = () => {
    const conv = state.conversations[state.selectedConvId];
    const contact = state.contacts.find((c) => c.userId === conv.peerId);
    openDialog(
      'End-to-End Encryption Verification',
      `
        <p><strong>Cipher Suite:</strong> X25519 + Ed25519 + HKDF-SHA256 + AES-256-GCM</p>
        <p><strong>Contact:</strong> ${contact?.displayName ?? conv.title}</p>
        <p><strong>Key Fingerprint:</strong></p>
        <code class="mono">${contact?.fingerprint ?? '—'}</code>
        <p class="subtitle">Relay nodes and the NestJS backend never possess private keys and cannot decrypt message payloads.</p>
      `,
    );
  };

  document.getElementById('btn-show-my-qr').onclick = () => {
    openDialog(
      'My Hybrid Identity QR Payload',
      `
        <p><strong>Permanent User ID:</strong> <code class="mono">${state.identity.userId}</code></p>
        <p><strong>Fingerprint:</strong></p>
        <code class="mono">${state.identity.fingerprint}</code>
        <p class="subtitle">Share this verified public identity payload with nearby peers to establish a trusted E2EE session.</p>
      `,
    );
  };

  document.getElementById('btn-add-contact').onclick = () => {
    const name = prompt('Contact Display Name:');
    if (!name) return;
    const userId = `usr_${Math.random().toString(16).slice(2, 18)}`;
    state.contacts.unshift({
      userId,
      displayName: name,
      username: name.toLowerCase().replace(/\s+/g, '_'),
      verified: false,
      fingerprint: '7E12 44A0 9C3B 11F8 6D20 55E9 8A1C 30B4',
    });
    const convId = `conv_${Date.now()}`;
    state.conversations[convId] = { id: convId, peerId: userId, title: name, messages: [] };
    state.selectedConvId = convId;
    renderContacts();
    renderConversations();
    renderMessages();
  };

  document.getElementById('btn-new-chat').onclick = () => {
    document.querySelector('[data-view="contacts"]').click();
  };

  document.getElementById('toggle-relay-mode').onchange = (e) => {
    state.relayMode = e.target.checked;
    logActivity(`Mesh Relay Mode ${state.relayMode ? 'ENABLED' : 'DISABLED'}`);
  };

  document.querySelectorAll('.seg-btn').forEach((btn) => {
    btn.onclick = () => applyTheme(btn.dataset.theme);
  });
  applyTheme(localStorage.getItem('color-scheme') || 'system');

  document.getElementById('link-account-form').onsubmit = async (e) => {
    e.preventDefault();
    const statusEl = document.getElementById('link-status');
    const username = document.getElementById('link-username').value.trim();
    const email = document.getElementById('link-email').value.trim() || undefined;
    const password = document.getElementById('link-password').value;

    statusEl.textContent = 'Linking permanent local identity to NestJS backend...';
    try {
      const res = await fetch(`${API_BASE}/auth/register`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          userId: state.identity.userId,
          deviceId: state.identity.deviceId,
          deviceName: 'Offline Connect Web Companion',
          displayName: state.identity.displayName,
          username,
          email,
          password,
          identityPublicKey: state.identity.publicKeyB64,
          signingPublicKey: state.identity.publicKeyB64,
          keyFingerprint: state.identity.fingerprint,
        }),
      });
      const data = await res.json();
      if (!res.ok) throw new Error(data.message || 'Registration failed');
      state.identity.username = data.user.username;
      state.identity.registrationStatus = 'REGISTERED';
      localStorage.setItem('offline_connect_identity', JSON.stringify(state.identity));
      statusEl.textContent = `Linked @${data.user.username} preserving permanent ID ${data.user.id}!`;
      renderSettings();
      logActivity(`Linked hybrid identity @${data.user.username} to NestJS backend`);
    } catch (err) {
      statusEl.textContent = `Could not reach backend (${err.message}). Local offline identity remains active.`;
    }
  };

  renderConversations();
  renderMessages();
  renderContacts();
  renderNearby();
  renderSettings();
  renderNetwork();
  checkBackendHealth();
}

bootstrap();
