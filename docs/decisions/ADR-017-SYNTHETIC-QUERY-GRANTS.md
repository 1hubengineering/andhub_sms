# ADR 017 · Independent synthetic query grants

**Status** — Owner-authorized Pixel 4 implementation

Use one scoped native read engine for independently approved Android, REST and MCP clients. Preserve the legacy debug Binder projection and the legacy synthetic presets. The owner review is the only way to approve or edit a grant. Bind Android approval requests to the caller's verified installation. Use separate, temporary localhost credentials for REST and MCP. Each grant has its own revision and credential generation.

Explicit approval of verification messages permits their full original text, including when ordinary message text is off. Apply sender, SIM, date, direction and operation limits first. Other protected and unclassified messages remain withheld. Synthetic verification messages are explicitly classified fixture data. Activation for real verification messages requires a separately tested classifier, provider and transport.

Use the foreground, unlocked, IPv4-loopback debug listener and the existing protocol revision. Keep normal release permissions, LAN and remote services behind their existing decisions. Use the existing synthetic previews as the fallback for legacy clients.
