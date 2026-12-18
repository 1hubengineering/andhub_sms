# Owner experience

Use Flutter Material 3 with **Home**, **Apps**, **Activity**, and **Settings** on compact screens. Use a navigation rail when space permits. Prefer labels such as **Share SMS**, **Stop sharing**, and **Review SMS**. Keep protocol detail on developer surfaces. Support TalkBack, system text scaling, touch sizes, focus restoration, icon plus text for status, and reduced motion. [Flutter accessibility](https://docs.flutter.dev/ui/accessibility-and-internationalization/accessibility)

## Android management preview

| Area | Available workflow |
| --- | --- |
| Home | Show the native sharing state and unexpired pairing count. Open the sample setup guide, manage apps, pause sharing or start the separate built-in demo counter. |
| Apps | Review the fixed fictional sender, fields, incoming direction, preset and expiry. Pair a simulated app or review an installed sample's package and signing certificate. Replace its preset, rotate or revoke the grant. A simulated access check returns a count or a policy denial. |
| Activity | Refresh and filter redacted access changes and reads from the latest 64 events in the current native process. The SMS action area shows when the journal is unavailable. |
| Settings | Show the currently supported permission and transport paths, privacy information, diagnostics and build version. A confirmed **Revoke all pairings** pauses sharing and removes all pairings in one native update. |
| Local HTTP preview | Start one foreground session from an eligible simulated pairing. The screen shows REST and MCP addresses, credential, expiry, stop controls and a status-only grant check. The check invokes the same authenticated REST status handler. Leaving the preview or locking the screen closes the listener. |
| Explorers | Read the six enabled REST/MCP operation descriptors from the same native registry that serves the preview. Inspect fixture examples without opening a listener or disclosing a credential. |

The preview requests no SMS or Contacts permission. Real provider access, arbitrary sender groups and custom date/field editing depend on the corresponding native policy capabilities. Device-approved send review needs the native P3-03 journal. Android locale formatting applies to displayed dates and times. App copy is in a single English ARB catalog with generated Flutter delegates. Amharic and Afaan Oromo require translation and platform locale review. [Flutter internationalization](https://docs.flutter.dev/ui/internationalization)

## Product screen requirements

| Screen | Information, actions and exceptional states |
| --- | --- |
| Welcome and permission setup | Explain inbox source and where authorized results go. Select capabilities before requesting OS permissions. Distinguish decline, permanent denial and installer block. Offer synthetic demo when a real grant is unavailable. |
| Service dashboard | Show paused/active sharing, available capabilities, connected app count, recent activity and stop-sharing. Show API and MCP off, starting, active, expiring or stopped independently of native sharing. |
| Authentication settings and presets | Offer offline read, restricted financial read, device-reviewed send when released, and advanced custom. Summarize apps, operations, data, exposure, expiry and review before committing. |
| Custom endpoint permissions | Group status, read, draft, send and send-status. Set allowed direction, date range, returned fields, limits, expiry and sender groups. Explain denials. |
| Allowed contacts and providers | In the Android inbox query trial, browse or search contacts by name, select exact addresses from one or more contacts, or enter phone numbers, short codes and sender IDs manually. Show contact names and exact addresses during review. Save the addresses. Contact changes require explicit approval of a new address. |
| Sender groups | Create and rename groups. Show affected apps and fixture previews. Remove members and immediately invalidate grants/cursors as applicable. |
| Connected applications and credentials | Show verified package/signer summary or pairing label, last use, granted fields, expiry, revoke/rotate. Reveal a credential once where needed, with no automatic clipboard copy. |
| Active connections and network exposure | Show exact boundary, identity, stop, and expiry. Owner starts a listener explicitly. Provide a reason for unsupported interfaces. |
| API endpoint and MCP tool explorers | Show operation, version, examples, required grant and current availability. Preload synthetic examples. Live calls use the normal grant and send approval. |
| Connection instructions | Explain the exact host/transport path, address, and data destination. Provide a harmless capability test that reads no messages. |
| SMS action and security history | List pending review and recent send outcomes with masked address. Show redacted permission, grant, auth, revocation and lifecycle events, with filters and retention. |
| Diagnostics and troubleshooting | Distinguish permission, listener, network, unavailable SIM and incompatible host. Export only opt-in redacted data. |
| Privacy, emergency revocation and about | Preview retention, deletion, external copies and backup implications. Pause stops listeners and blocks sharing. Revocation removes credentials and grants. Show app version, approved license and reporting channel. |

## Critical flows

- **Pair an app.** Open AndHub explicitly, verify app identity or pairing proof, choose the exact grant, review the summary, then allow. A decline grants no access.
- **Send a draft.** Review the full recipient and body, SIM, originating client, estimated segments, carrier charge implications and expiry. Approve or decline on the device. Show the recorded outcome after the native checks.
- **Stop sharing.** Use Home or the service notification. Stop listeners and deny access while paused. Show what happened to pending actions and what external recipients may have retained.

Use Flutter ARB and locale-independent wire values. Preserve Ethiopic text and sender display without coercing identifiers. Use UTC on the wire and device locale for display. Test pseudo-localization and review Amharic (`am`) and Afaan Oromo (`om`) copy with native speakers before claiming support. [Flutter internationalization](https://docs.flutter.dev/ui/accessibility-and-internationalization/internationalization)
