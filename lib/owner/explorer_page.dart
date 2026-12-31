import 'package:material_ui/material_ui.dart';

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
      ],
    );
  }
}
