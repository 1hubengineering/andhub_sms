// Run the official Inspector locally with an ephemeral fixture credential.
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const [, , entry, mode, method, tool] = process.argv;
const token = process.env.ANDHUB_MCP_FIXTURE_BEARER ?? '';
if (!/^[A-Za-z0-9_-]{43}$/.test(token)) throw new Error('Missing fixture credential');

if (mode) {
  // Set Inspector's JavaScript argv in-process to keep the header out of the OS argv.
  delete process.env.ANDHUB_MCP_FIXTURE_BEARER;
  const key = mode === 'valid' ? token : '0'.repeat(43);
  process.argv = [process.execPath, entry, 'http://127.0.0.1:18765/mcp/v1', '--transport', 'http',
    '--stored-auth-only', '--method', method, '--header', `Authorization: Bearer ${key}`,
    ...(tool ? ['--tool-name', tool] : [])];
  await import(pathToFileURL(entry).href);
} else {
  const version = spawnSync(process.execPath, [entry, '--version'], { encoding: 'utf8', timeout: 12000 });
  if (version.status !== 0 || !/\b2\.19\.0\b/.test(version.stdout)) throw new Error('Use Inspector CLI 2.19.0');

  function run(access, rpc, toolName) {
    const state = mkdtempSync(join(tmpdir(), 'andhub-mcp-inspector-'));
    try {
      const child = spawnSync(process.execPath, [fileURLToPath(import.meta.url), entry, access, rpc,
        ...(toolName ? [toolName] : [])], { encoding: 'utf8', timeout: 12000, env: { ...process.env,
        MCP_CLIENT_CONFIG_PATH: join(state, 'client.json'),
        MCP_INSPECTOR_OAUTH_STATE_PATH: join(state, 'oauth.json'), MCP_INSPECTOR_PERSIST_TOKENS: 'false',
      } });
      if (child.error) throw new Error(`Inspector ${rpc} did not complete (${child.error.code})`);
      return child;
    } finally {
      rmSync(state, { recursive: true, force: true });
    }
  }

  const listed = run('valid', 'tools/list');
  assert.equal(listed.status, 0, 'Inspector list failed');
  assert.ok(/sms_list_messages/.test(listed.stdout) && !/sms_send_draft/.test(listed.stdout), 'Unexpected tool list');
  const called = run('valid', 'tools/call', 'sms_status');
  assert.equal(called.status, 0, 'Inspector call failed');
  assert.ok(/sms_read/.test(called.stdout), 'Missing structured fixture status');
  const denied = run('invalid', 'tools/list');
  assert.notEqual(denied.status, 0, 'Inspector accepted an invalid credential');
  assert.ok(/401|unauthorized|auth_required/i.test(denied.stderr + denied.stdout), 'Unexpected Inspector denial');
  assert.equal(run('valid', 'tools/list').status, 0, 'Inspector reconnect failed');
  console.log('P6_INSPECTOR_PASS version=2.19.0 list call invalid_auth reconnect');
}
