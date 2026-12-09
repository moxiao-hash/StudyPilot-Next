// Self-contained Node WebCrypto pairing probe for agent-service interop tests.
// Replaces the deleted web fixture (web/tests/floating-agent/fixtures/pairingProbeCli.ts,
// removed in 865bff5): no dependency on any web build artifact.
// Protocol: studypilot-local-pairing-v1 — P-256 ECDH + HKDF-SHA256 + AES-256-GCM + HMAC-SHA256
// (identical to the retired web localPairing.ts). Private keys stay non-extractable
// in memory; raw bearer tokens are never written to stdout or disk.
// Commands (JSON lines on stdin, JSON lines on stdout):
//   {"cmd":"start","baseUrl":"http://127.0.0.1:<port>/agent/v1","origin":"http://localhost:5173"}
//   {"cmd":"poll"} | {"cmd":"check-auth"} | {"cmd":"cancel"} | {"cmd":"exit"}

import * as readline from 'node:readline'

const PAIRING_PROTOCOL_VERSION = 'studypilot-local-pairing-v1'
const subtle = globalThis.crypto.subtle

function b64urlEncode(bytes) {
  return Buffer.from(bytes).toString('base64').replace(/\+/g, '-').replace(/\//g, '_').replace(/=/g, '')
}

function b64urlDecode(str) {
  return new Uint8Array(Buffer.from(str.replace(/-/g, '+').replace(/_/g, '/'), 'base64'))
}

function validateLoopbackUrl(baseUrl) {
  const url = new URL(baseUrl)
  if (!['http:', 'https:'].includes(url.protocol) || !['localhost', '127.0.0.1', '[::1]'].includes(url.hostname)) {
    throw new Error('pairing only supports loopback baseUrl')
  }
  return url
}

function toCallableBytes(buffer) {
  return new Uint8Array(buffer)
}

// In-memory paired authorization, keyed by baseUrl (mirrors the retired web client's
// installPairedAuthorization/hasTrialAuthorization, but install-only-in-memory).
const authorizations = new Map()

function installPairedAuthorization(baseUrl, token, expiresAtMs) {
  authorizations.set(baseUrl, { token, expiresAtMs })
}

function hasTrialAuthorization(baseUrl) {
  const entry = authorizations.get(baseUrl)
  return Boolean(entry && entry.token && entry.expiresAtMs > Date.now())
}

let current = null // { handle fields..., derived hmacKey, aesKey, aadBytes, counter, closed, settled }

async function startLocalPairing(baseUrl, expectedOrigin) {
  const targetUrl = validateLoopbackUrl(baseUrl)
  const base = baseUrl.replace(/\/+$/, '')

  const clientKeyPair = await subtle.generateKey(
    { name: 'ECDH', namedCurve: 'P-256' },
    false,
    ['deriveBits'],
  )
  const clientPubRaw = toCallableBytes(await subtle.exportKey('raw', clientKeyPair.publicKey))
  if (clientPubRaw.length !== 65 || clientPubRaw[0] !== 0x04) {
    throw new Error('invalid client public key')
  }
  const clientPublicKey = b64urlEncode(clientPubRaw)
  const nonceBytes = globalThis.crypto.getRandomValues(new Uint8Array(32))
  const nonce = b64urlEncode(nonceBytes)

  const startResp = await fetch(`${base}/pairing/start`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Origin: expectedOrigin },
    redirect: 'error',
    body: JSON.stringify({ publicKey: clientPublicKey, nonce }),
  })
  if (!startResp.ok) {
    throw new Error(`pairing start failed (${startResp.status}): ${await startResp.text()}`)
  }
  const startData = await startResp.json()
  if (startData.version !== PAIRING_PROTOCOL_VERSION) throw new Error(`unsupported pairing version: ${startData.version}`)
  if (startData.origin !== expectedOrigin) throw new Error(`origin mismatch: ${startData.origin} != ${expectedOrigin}`)
  if (startData.host !== targetUrl.host) throw new Error(`host mismatch: ${startData.host} != ${targetUrl.host}`)
  if (!startData.pairId || !startData.instanceId || !startData.compareCode || !startData.owner) {
    throw new Error('pairing start response missing required fields')
  }

  const serverPubBytes = b64urlDecode(startData.serverPublicKey)
  if (serverPubBytes.length !== 65 || serverPubBytes[0] !== 0x04) throw new Error('invalid server public key')

  const aadBytes = new TextEncoder().encode(JSON.stringify([
    startData.version, startData.instanceId, startData.pairId,
    clientPublicKey, startData.serverPublicKey, nonce,
    startData.origin, startData.host, startData.owner,
  ]))

  const importedServerKey = await subtle.importKey('raw', serverPubBytes, { name: 'ECDH', namedCurve: 'P-256' }, false, [])
  const sharedSecretBits = await subtle.deriveBits({ name: 'ECDH', public: importedServerKey }, clientKeyPair.privateKey, 256)
  const hkdfKey = await subtle.importKey('raw', sharedSecretBits, { name: 'HKDF' }, false, ['deriveBits'])
  const derivedBits = await subtle.deriveBits({ name: 'HKDF', hash: 'SHA-256', salt: nonceBytes, info: aadBytes }, hkdfKey, 512)
  const aesKey = await subtle.importKey('raw', derivedBits.slice(0, 32), { name: 'AES-GCM' }, false, ['decrypt'])
  const hmacKey = await subtle.importKey('raw', derivedBits.slice(32, 64), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign'])

  const expiresAtMs = typeof startData.expiresAt === 'number'
    ? (startData.expiresAt < 10_000_000_000 ? startData.expiresAt * 1000 : startData.expiresAt)
    : Date.parse(String(startData.expiresAt))
  if (Number.isNaN(expiresAtMs) || expiresAtMs <= Date.now()) throw new Error('pairing session already expired')

  return {
    baseUrl: base, startData, expiresAtMs, aesKey, hmacKey, aadBytes, counter: 0, closed: false, settled: null,
  }
}

async function signProof(session, action, counter) {
  const message = new TextEncoder().encode(JSON.stringify([action, session.startData.pairId, counter]))
  return b64urlEncode(toCallableBytes(await subtle.sign('HMAC', session.hmacKey, message)))
}

async function pollPairing(session) {
  if (session.settled) return { status: session.settled }
  if (session.closed) return { status: 'cancelled' }
  if (Date.now() > session.expiresAtMs) { session.settled = 'expired'; session.closed = true; return { status: 'expired' } }
  session.counter += 1
  const proof = await signProof(session, 'poll', session.counter)
  const resp = await fetch(`${session.baseUrl}/pairing/poll`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Origin: session.startData.origin },
    redirect: 'error',
    body: JSON.stringify({ pairId: session.startData.pairId, counter: session.counter, proof }),
  })
  if (!resp.ok) {
    if (resp.status === 403 || resp.status === 401) { session.settled = 'denied'; session.closed = true; return { status: 'denied' } }
    if (resp.status === 410) { session.settled = 'expired'; session.closed = true; return { status: 'expired' } }
    throw new Error(`pairing poll failed (${resp.status}): ${await resp.text()}`)
  }
  const body = await resp.json()
  if (body.status === 'pending') return { status: 'pending' }
  if (['denied', 'expired', 'cancelled'].includes(body.status)) { session.settled = body.status; session.closed = true; return { status: body.status } }
  if (body.status !== 'approved') return { status: 'pending' }
  if (!body.iv || !body.ciphertext) throw new Error('approved response missing iv/ciphertext')
  let decrypted
  try {
    decrypted = await subtle.decrypt({ name: 'AES-GCM', iv: b64urlDecode(body.iv), additionalData: session.aadBytes }, session.aesKey, b64urlDecode(body.ciphertext))
  } catch {
    throw new Error('credential decryption failed (AAD binding verification failed)')
  }
  const grant = JSON.parse(new TextDecoder().decode(decrypted))
  if (!grant.token) throw new Error('decrypted credential missing token')
  const grantExpiresAtMs = typeof grant.expiresAt === 'number'
    ? (grant.expiresAt < 10_000_000_000 ? grant.expiresAt * 1000 : grant.expiresAt)
    : Date.parse(String(grant.expiresAt))
  if (Number.isNaN(grantExpiresAtMs) || grantExpiresAtMs <= Date.now()) throw new Error('decrypted credential expired')
  for (const field of ['owner', 'instanceId', 'origin', 'host']) {
    if (grant[field] !== session.startData[field]) throw new Error(`credential ${field} mismatch`)
  }
  installPairedAuthorization(session.baseUrl, grant.token, grantExpiresAtMs)
  session.settled = 'approved'; session.closed = true
  return { status: 'approved' }
}

async function cancelPairing(session) {
  if (!session || session.closed) return
  session.closed = true; session.settled = 'cancelled'
  try {
    session.counter += 1
    const proof = await signProof(session, 'cancel', session.counter)
    await fetch(`${session.baseUrl}/pairing/cancel`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Origin: session.startData.origin },
      redirect: 'error',
      body: JSON.stringify({ pairId: session.startData.pairId, counter: session.counter, proof }),
    })
  } catch { /* best-effort */ }
}

async function checkAuth(baseUrl) {
  const entry = authorizations.get(baseUrl)
  if (!hasTrialAuthorization(baseUrl)) return false
  // Real closed loop: the decrypted bearer must actually authenticate against the server.
  const resp = await fetch(`${baseUrl}/settings/key`, {
    method: 'GET',
    headers: { Authorization: `Bearer ${entry.token}`, Origin: entryOrigin(baseUrl) },
    redirect: 'error',
  })
  return resp.ok
}

let lastOrigin = null
function entryOrigin() { return lastOrigin }

function send(obj) { process.stdout.write(`${JSON.stringify(obj)}\n`) }

const rl = readline.createInterface({ input: process.stdin, terminal: false })
rl.on('line', async (line) => {
  const trimmed = line.trim()
  if (!trimmed) return
  let msg
  try { msg = JSON.parse(trimmed) } catch {
    const parts = trimmed.split(/\s+/)
    msg = { cmd: parts[0], baseUrl: parts[1] }
  }
  try {
    switch (msg.cmd) {
      case 'start': {
        const baseUrl = msg.baseUrl || 'http://127.0.0.1:8100/agent/v1'
        lastOrigin = msg.origin || process.env.PAIRING_TEST_ORIGIN || 'http://localhost:5173'
        current = await startLocalPairing(baseUrl, lastOrigin)
        send({
          ok: true, status: 'pending',
          version: current.startData.version, pairId: current.startData.pairId,
          instanceId: current.startData.instanceId, owner: current.startData.owner,
          origin: current.startData.origin, host: current.startData.host,
          compareCode: current.startData.compareCode, expiresAt: current.expiresAtMs,
        })
        break
      }
      case 'poll': {
        if (!current) { send({ ok: false, error: 'no active pairing session' }); break }
        const res = await pollPairing(current)
        send({ ok: true, status: res.status, hasTrialAuthorization: hasTrialAuthorization(current.baseUrl) })
        break
      }
      case 'cancel':
        await cancelPairing(current)
        send({ ok: true, status: 'cancelled' })
        break
      case 'check-auth': {
        const baseUrl = msg.baseUrl || current?.baseUrl
        send({ ok: true, hasTrialAuthorization: baseUrl ? await checkAuth(baseUrl) : false })
        break
      }
      case 'exit':
      case 'quit':
        await cancelPairing(current)
        send({ ok: true, exiting: true })
        process.exit(0)
        break
      default:
        send({ ok: false, error: `unknown command: ${msg.cmd}` })
    }
  } catch (err) {
    send({ ok: false, error: err instanceof Error ? err.message : String(err) })
  }
})
