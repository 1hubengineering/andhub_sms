import 'dart:convert';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'management_pages.dart';
import 'owner_foundation.g.dart';
import 'owner_widgets.dart';

class ConnectionsContent extends StatelessWidget {
  const ConnectionsContent({required this.debugAvailable, super.key});

  final bool debugAvailable;

  @override
  Widget build(BuildContext context) {
    final l10n = context.strings;
    return OwnerList(
      children: [
        OwnerPanel(
          children: [
            OwnerHeading(l10n.nativeAndroid),
            const SizedBox(height: 6),
            Text(
              debugAvailable
                  ? l10n.nativeAndroidDetail
                  : l10n.nativeAndroidUnavailable,
            ),
          ],
        ),
        OwnerPanel(
          children: [
            OwnerHeading(debugAvailable ? l10n.previewOff : l10n.localPreview),
            const SizedBox(height: 6),
            Text(
              debugAvailable ? l10n.localhostDetail : l10n.previewUnavailable,
            ),
            if (debugAvailable) ...[
              const SizedBox(height: 8),
              Text(l10n.connectionInstructions),
            ],
          ],
        ),
        if (debugAvailable) ...[
          OwnerLink(
            icon: Icons.code,
            title: l10n.restExplorer,
            onTap: () => openOwnerPage(
              context,
              l10n.restExplorer,
              const _Explorer(mcp: false),
            ),
          ),
          OwnerLink(
            icon: Icons.integration_instructions_outlined,
            title: l10n.mcpExplorer,
            onTap: () => openOwnerPage(
              context,
              l10n.mcpExplorer,
              const _Explorer(mcp: true),
            ),
          ),
        ],
        OwnerPanel(
          children: [
            OwnerHeading(l10n.networkExposure),
            const SizedBox(height: 6),
            Text(l10n.onlyLoopback),
          ],
        ),
      ],
    );
  }
}

class _Explorer extends StatefulWidget {
  const _Explorer({required this.mcp});

  final bool mcp;

  @override
  State<_Explorer> createState() => _ExplorerState();
}

class _ExplorerState extends State<_Explorer> {
  final _api = OwnerLoopbackApi();
  late Future<List<PreviewOperation>> _operations;

  @override
  void initState() {
    super.initState();
    _operations = _load();
  }

  Future<List<PreviewOperation>> _load() async {
    try {
      return await _api.operations();
    } on PlatformException {
      return const [];
    }
  }

  String _title(BuildContext context, String name) {
    final l10n = context.strings;
    return switch (name) {
      'sms_status' => l10n.endpointStatus,
      'sms_permission_status' => l10n.endpointPermissions,
      'sms_current_client' => l10n.endpointClient,
      'sms_access' => l10n.endpointAccess,
      'sms_list_messages' => l10n.endpointList,
      'sms_get_message' => l10n.endpointMessage,
      _ => name,
    };
  }

  String _example(PreviewOperation operation) {
    const window = {
      'from': '1970-01-01T00:00:00Z',
      'until': '1970-01-01T00:00:10Z',
    };
    const messageId = '00000000-0000-0000-0000-000000000000';
    if (!widget.mcp) {
      final query = operation.mcpTool == 'sms_list_messages'
          ? '?${Uri(queryParameters: window).query}'
          : '';
      return 'GET ${operation.restPath.replaceAll('{id}', messageId)}$query';
    }
    final arguments = switch (operation.mcpTool) {
      'sms_list_messages' => window,
      'sms_get_message' => {'messageId': messageId},
      _ => <String, String>{},
    };
    return const JsonEncoder.withIndent('  ').convert({
      'jsonrpc': '2.0',
      'id': 1,
      'method': 'tools/call',
      'params': {'name': operation.mcpTool, 'arguments': arguments},
    });
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.strings;
    return FutureBuilder<List<PreviewOperation>>(
      future: _operations,
      builder: (context, snapshot) {
        final operations = snapshot.data ?? const <PreviewOperation>[];
        return OwnerList(
          children: [
            OwnerHeading(
              widget.mcp ? l10n.mcpVersion : l10n.restVersion,
              large: true,
            ),
            const SizedBox(height: 8),
            Text(l10n.explorerDetail),
            const SizedBox(height: 14),
            if (snapshot.connectionState != ConnectionState.done)
              const LinearProgressIndicator()
            else if (operations.isEmpty)
              OwnerPanel(
                children: [
                  Text(l10n.catalogEmpty),
                  OutlinedButton(
                    onPressed: () => setState(() => _operations = _load()),
                    child: Text(l10n.retry),
                  ),
                ],
              ),
            for (final operation in operations)
              Card(
                margin: const EdgeInsets.only(bottom: 8),
                elevation: 0,
                color: Theme.of(context).colorScheme.surfaceContainerLow,
                clipBehavior: Clip.antiAlias,
                child: ExpansionTile(
                  title: Text(_title(context, operation.mcpTool)),
                  subtitle: Text(
                    widget.mcp ? operation.mcpTool : operation.restPath,
                  ),
                  expandedCrossAxisAlignment: CrossAxisAlignment.start,
                  childrenPadding: const EdgeInsetsDirectional.fromSTEB(
                    16,
                    0,
                    16,
                    12,
                  ),
                  children: [
                    Text(l10n.explorerScope),
                    const SizedBox(height: 8),
                    Text(l10n.exampleRequest),
                    SelectableText(_example(operation)),
                  ],
                ),
              ),
          ],
        );
      },
    );
  }
}
