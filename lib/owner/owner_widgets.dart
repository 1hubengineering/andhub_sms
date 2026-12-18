import 'package:material_ui/material_ui.dart';

import '../l10n/generated/app_localizations.dart';
import 'owner_foundation.g.dart';

extension OwnerStrings on BuildContext {
  AppLocalizations get strings => AppLocalizations.of(this)!;

  String localTime(int epochMillis) {
    final local = DateTime.fromMillisecondsSinceEpoch(epochMillis);
    final material = MaterialLocalizations.of(this);
    final date = material.formatMediumDate(local);
    final time = material.formatTimeOfDay(
      TimeOfDay.fromDateTime(local),
      alwaysUse24HourFormat: MediaQuery.alwaysUse24HourFormatOf(this),
    );
    return '$date · $time';
  }
}

extension OwnerClient on SampleClient {
  String label(AppLocalizations strings) => switch (this) {
    SampleClient.expenses => strings.expenses,
    SampleClient.reconciliation => strings.reconciliation,
  };

  IconData get icon => switch (this) {
    SampleClient.expenses => Icons.account_balance_wallet_outlined,
    SampleClient.reconciliation => Icons.fact_check_outlined,
  };
}

class OwnerList extends StatelessWidget {
  const OwnerList({required this.children, this.storageKey, super.key});

  final List<Widget> children;
  final String? storageKey;

  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, box) => ListView(
      key: storageKey == null ? null : PageStorageKey(storageKey),
      padding: EdgeInsets.symmetric(
        horizontal: box.maxWidth > 680 ? (box.maxWidth - 664) / 2 : 20,
        vertical: 16,
      ),
      children: children,
    ),
  );
}

class OwnerPanel extends StatelessWidget {
  const OwnerPanel({required this.children, this.color, super.key});

  final List<Widget> children;
  final Color? color;

  @override
  Widget build(BuildContext context) => Card(
    margin: const EdgeInsets.only(bottom: 12),
    elevation: 0,
    color: color ?? Theme.of(context).colorScheme.surfaceContainerLow,
    child: Padding(
      padding: const EdgeInsets.all(18),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: children,
      ),
    ),
  );
}

class OwnerHeading extends StatelessWidget {
  const OwnerHeading(this.text, {this.large = false, super.key});

  final String text;
  final bool large;

  @override
  Widget build(BuildContext context) => Semantics(
    header: true,
    child: Text(
      text,
      style: large
          ? Theme.of(context).textTheme.headlineMedium
          : Theme.of(context).textTheme.titleLarge,
    ),
  );
}

class OwnerLink extends StatelessWidget {
  const OwnerLink({
    required this.icon,
    required this.title,
    this.subtitle,
    required this.onTap,
    super.key,
  });

  final IconData icon;
  final String title;
  final String? subtitle;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) => Card(
    margin: const EdgeInsets.only(bottom: 8),
    elevation: 0,
    color: Theme.of(context).colorScheme.surfaceContainerLow,
    clipBehavior: Clip.antiAlias,
    child: ListTile(
      contentPadding: const EdgeInsetsDirectional.fromSTEB(16, 6, 14, 6),
      leading: Icon(icon),
      title: Text(title),
      subtitle: subtitle == null ? null : Text(subtitle!),
      trailing: const Icon(Icons.chevron_right),
      onTap: onTap,
    ),
  );
}

Future<bool> confirmOwnerAction(
  BuildContext context,
  String title,
  String detail,
  String action,
) async =>
    await showDialog<bool>(
      context: context,
      builder: (dialog) => AlertDialog(
        scrollable: true,
        title: Text(title),
        content: Text(detail),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(dialog),
            child: Text(context.strings.cancel),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(dialog, true),
            child: Text(action),
          ),
        ],
      ),
    ) ??
    false;
