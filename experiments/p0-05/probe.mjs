import assert from 'node:assert/strict';
import http from 'node:http';
import { setTimeout as delay } from 'node:timers/promises';

const authority = '127.0.0.1:18765';
const token = process.env.ANDHUB_LAB_FIXTURE_KEY;
const mode = process.argv[2];
const legacy = '2025-11-25';

async function request(path, { method = 'GET', header = {}, body, auth = token } = {}) {
  return new Promise((resolve, reject) => {
    const headers = { Host: authority, Accept: 'application/json, text/event-stream', ...header };
    if (auth) headers.Authorization = `Bearer ${auth}`;
    if (body !== undefined) {
      headers['Content-Type'] = 'application/json';
      headers['Content-Length'] = Buffer.byteLength(body);
    }
    const call = http.request({
      hostname: '127.0.0.1', port: 18765, path, method, headers,
      agent: false, signal: AbortSignal.timeout(3000),
    }, (response) => {
      const chunks = [];
      let size = 0;
      response.on('data', (chunk) => {
        size += chunk.length;
        if (size > 32768) call.destroy(new Error('Fixture response exceeded cap'));
        else chunks.push(chunk);
      });
      response.on('error', reject);
      response.on('end', () => resolve({
        status: response.statusCode,
        header: response.headers,
        body: Buffer.concat(chunks).toString('utf8'),
      }));
    });
    call.on('error', reject);
    call.end(body);
  });
}

function jsonReply(response) {
  if (response.body.trimStart().startsWith('{')) return JSON.parse(response.body);
  const event = response.body.split(/\r?\n/).find((line) => line.startsWith('data: '));
  assert.ok(event, 'Expected an MCP JSON response');
  return JSON.parse(event.slice(6));
}

function rpc(method, params = {}, options = {}) {
  const { id = 1, notification = false, ...requestOptions } = options;
  const body = JSON.stringify({ jsonrpc: '2.0', ...(notification ? {} : { id }), method, params });
  return request('/mcp', { method: 'POST', body, ...requestOptions });
}

async function expectClosed() {
  for (let n = 0; n < 16; n += 1) {
    try {
      await request('/health');
    } catch (error) {
      if (['ECONNREFUSED', 'ECONNRESET', 'EPIPE'].includes(error.code)) {
        console.log('P005_SOCKET_CLOSED');
        return;
      }
      throw error;
    }
    await delay(250);
  }
  throw new Error('Fixture socket still accepted HTTP requests');
}

async function health() {
  const answer = await request('/health');
  assert.equal(answer.status, 200);
  assert.equal(JSON.parse(answer.body).status, 'fixture-only');
}

async function wire() {
  await health();
  assert.equal((await request('/health', { auth: '' })).status, 401);
  assert.equal((await request('/health', { auth: 'invalid-fixture-key' })).status, 401);
  assert.equal((await request('/health', { header: { Origin: 'https://example.invalid' } })).status, 403);
  assert.equal((await request('/health', { header: { Host: 'example.invalid' } })).status, 403);
  assert.equal((await request('/mcp', { method: 'POST', body: 'x'.repeat(4097) })).status, 413);
  console.log('LOOPBACK_HTTP_PASS auth origin host size');

  const modern = '2026-07-28';
  const discovery = await rpc('server/discover', { _meta: { 'io.modelcontextprotocol/protocolVersion': modern } }, {
    header: { 'MCP-Protocol-Version': modern, 'MCP-Method': 'server/discover' },
  });
  let discoversModern = false;
  let discoveryCode = 'none';
  if (discovery.body) {
    try {
      const reply = jsonReply(discovery);
      discoveryCode = reply.error?.code ?? 'none';
      discoversModern = reply.result?.protocolVersions?.includes(modern) ?? false;
    } catch {
      // Older servers can reject the stateless profile as a plain HTTP error.
    }
  }
  console.log(`STATELESS_DISCOVERY http=${discovery.status} rpc=${discoveryCode} supported=${discoversModern}`);

  const init = await rpc('initialize', {
    protocolVersion: legacy,
    capabilities: {},
    clientInfo: { name: 'andhub-wire-lab', version: '1.0' },
  });
  assert.equal(init.status, 200);
  const reply = jsonReply(init);
  assert.equal(reply.result.protocolVersion, legacy);
  const session = init.header['mcp-session-id'];
  assert.ok(session, 'Legacy session header missing');
  const header = { 'MCP-Protocol-Version': legacy, 'Mcp-Session-Id': session };
  assert.equal((await rpc('notifications/initialized', {}, { header, notification: true })).status, 202);

  assert.equal((await rpc('tools/list', {}, { header, auth: '' })).status, 401);
  const listed = await rpc('tools/list', {}, { header, id: 2 });
  assert.equal(listed.status, 200);
  const tools = jsonReply(listed).result.tools.map(({ name }) => name).sort();
  assert.deepEqual(tools, ['sms_list_messages', 'sms_status']);

  const call = await rpc('tools/call', { name: 'sms_list_messages', arguments: {} }, { header, id: 3 });
  assert.equal(call.status, 200);
  assert.equal(jsonReply(call).result.content[0].text, 'synthetic-row-1');
  const unknown = await rpc('tools/call', { name: 'sms_send', arguments: { approved: true } }, { header, id: 4 });
  const denied = jsonReply(unknown);
  assert.ok(denied.error || denied.result?.isError, 'Unknown mutation unexpectedly available');
  const remove = await request('/mcp', { method: 'DELETE', header });
  assert.ok([200, 202, 204].includes(remove.status));
  console.log(`LEGACY_MCP_PASS revision=${legacy} list call unauthenticated replay unknown_tool close`);
}

async function latency() {
  await health();
  const sample = async () => {
    const start = performance.now();
    await health();
    return performance.now() - start;
  };
  for (const clients of [1, 4]) {
    const samples = [];
    for (let i = 0; i < 100; i += clients) {
      samples.push(...await Promise.all(Array.from({ length: clients }, sample)));
    }
    samples.sort((a, b) => a - b);
    const pct = (p) => samples[Math.ceil(samples.length * p) - 1].toFixed(1);
    console.log(`LAB_HTTP_TIMING n=${samples.length} clients=${clients} p50_ms=${pct(0.5)} p95_ms=${pct(0.95)}`);
  }
}

if (mode !== 'closed') assert.match(token ?? '', /^[a-f0-9]{48}$/);
switch (mode) {
  case 'closed': await expectClosed(); break;
  case 'wire': await wire(); break;
  case 'health': await health(); console.log('FIXTURE_HEALTH_PASS'); break;
  case 'latency': await latency(); break;
  case 'rejected':
    assert.equal((await request('/health')).status, 401);
    console.log('OLD_FIXTURE_KEY_REJECTED');
    break;
  default: throw new Error('Unknown transport lab mode');
}
