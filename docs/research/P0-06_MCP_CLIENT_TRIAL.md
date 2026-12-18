# P0-06 · Local MCP client trial

15 December 2026 · Windows 11 host, Node 26.15.0, official MCP Inspector CLI 2.19.0 · Pixel 4 AVD (`Pixel_4`), Android API 37 · [P0-05 signed, minified fixture](P0-05_LOOPBACK_TRANSPORT.md).

| Check | Observation |
| --- | --- |
| Connectivity and protocol | The Inspector CLI used Streamable HTTP over a development-only ADB loopback forward. The server's successful raw handshake separately identified the `2025-11-25` profile. The newer stateless profile failed its direct discovery check. |
| Read | Inspector listed `sms_status` and `sms_list_messages` and returned the fixed synthetic row on tool call. No account was used. |
| Invalid credential and reconnect | Inspector exited with denial for an invalid key. A new valid process connected and listed both tools. The raw client verified HTTP 401 separately. Inspector ran with interactive OAuth and shared user-token lookup disabled using an isolated state path. |
| Approvals | The fixture exposes no write tool. A direct attempted send call with `approved: true` is tested as an unregistered tool. This does not establish action confirmation in any AI host. |

Result `P006_INSPECTOR_PASS version=2.19.0 list call rejected_credential new_connection`. The CLI run did not disclose credentials or log the returned payload. [Official Inspector](https://github.com/modelcontextprotocol/inspector)

Reproduce by installing `@modelcontextprotocol/inspector@2.19.0` into a separate temporary prefix with `npm install --ignore-scripts --no-audit`. Use `experiments\p0-05\verify.ps1 -Serial emulator-5554 -Sdk D:\Android\Sdk -Mode inspector -Inspector <prefix>\node_modules\@modelcontextprotocol\inspector\clients\cli\build\index.js`. This process uses only a short-lived lab credential. No public endpoint, provider account or cloud request was needed.

The project owner must provide a consenting test account or approve a named local AI-host configuration before the AI-host trial. Record the host version, region/account tier, transport, authentication, user confirmation and what leaves the workstation. An external endpoint, OAuth or tunnel requires its own authorized lab setup. Hold the compatibility and send-confirmation claims for ChatGPT, Claude, Gemini and Codex pending those trials. [Host research and lab procedures](AI_HOSTS.md) · [Compatibility matrix](../integration/AI_COMPATIBILITY.md)
