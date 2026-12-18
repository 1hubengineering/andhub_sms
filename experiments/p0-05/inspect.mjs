import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const token = process.env.ANDHUB_LAB_FIXTURE_KEY;

// Keep the fixture credential out of the OS command line. Both processes are local.
if (process.argv[2] === 'client') {
  const [, , , entry, method, credential, tool] = process.argv;
  const headers = credential === 'valid' ? token : 'invalid-fixture-key';
  assert.match(token ?? '', /^[a-f0-9]{48}$/);
  delete process.env.ANDHUB_LAB_FIXTURE_KEY;
  process.env.MCP_INSPECTOR_OAUTH_STATE_PATH = join(tmpdir(), `andhub-p006-${randomUUID()}.json`);
  process.env.MCP_INSPECTOR_PERSIST_TOKENS = 'false';
  process.argv = [process.execPath, entry, 'http://127.0.0.1:18765/mcp', '--transport', 'http', '--stored-auth-only',
    '--method', method, ...(tool ? ['--tool-name', tool] : []), '--header', `Authorization: Bearer ${headers}`];
  await import(pathToFileURL(entry).href);
} else {
  const entry = process.argv[2];
  function run(method, credential, tool) {
    const args = [fileURLToPath(import.meta.url), 'client', entry, method, credential];
    if (tool) args.push(tool);
    const result = spawnSync(process.execPath, args, { encoding: 'utf8', timeout: 12000 });
    if (result.error) throw new Error(`Inspector ${method} did not finish: ${result.error.code}`);
    return result;
  }

  const version = spawnSync(process.execPath, [entry, '--version'], { encoding: 'utf8', timeout: 10000 });
  assert.equal(version.status, 0, 'Could not identify Inspector CLI');
  assert.match(version.stdout, /\b2\.19\.0\b/);
  const listed = run('tools/list', 'valid');
  assert.equal(listed.status, 0, `Inspector tools/list exited ${listed.status}`);
  assert.match(listed.stdout, /sms_status/);
  assert.match(listed.stdout, /sms_list_messages/);
  assert.doesNotMatch(listed.stdout, /sms_send/);
  const called = run('tools/call', 'valid', 'sms_list_messages');
  assert.equal(called.status, 0, `Inspector tools/call exited ${called.status}`);
  assert.match(called.stdout, /synthetic-row-1/);
  const denied = run('tools/list', 'invalid');
  assert.notEqual(denied.status, 0, 'Inspector accepted an invalid credential');
  assert.ok(/401|unauthorized|auth_required/i.test(denied.stderr + denied.stdout), 'Unexpected Inspector denial');
  assert.doesNotMatch(denied.stdout, /sms_list_messages|synthetic-row-1/);
  const reconnect = run('tools/list', 'valid');
  assert.equal(reconnect.status, 0, `Inspector reconnect exited ${reconnect.status}`);
  assert.match(reconnect.stdout, /sms_list_messages/);
  console.log('P006_INSPECTOR_PASS version=2.19.0 list call rejected_credential new_connection');
}
