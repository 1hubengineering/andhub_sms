import 'package:material_ui/material_ui.dart';

import '../l10n/generated/app_localizations.dart';
import 'owner_foundation.g.dart';

class OwnerSmsResultSummary extends StatelessWidget {
  const OwnerSmsResultSummary({
    super.key,
    required this.count,
    required this.paged,
  });

  final int count;
  final bool paged;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final results = count == 1 ? '1 result' : '$count results';
    return Semantics(
      liveRegion: true,
      child: Padding(
        padding: const EdgeInsets.symmetric(vertical: 6),
        child: Text(
          paged ? '$results on this page' : results,
          style: theme.textTheme.labelSmall?.copyWith(
            color: theme.colorScheme.onSurfaceVariant,
          ),
        ),
      ),
    );
  }
}

class OwnerSmsPagination extends StatelessWidget {
  const OwnerSmsPagination({
    super.key,
    required this.page,
    required this.previous,
    required this.next,
  });

  final int page;
  final VoidCallback? previous;
  final VoidCallback? next;

  @override
  Widget build(BuildContext context) => Wrap(
    spacing: 8,
    crossAxisAlignment: WrapCrossAlignment.center,
    children: [
      OutlinedButton(onPressed: previous, child: const Text('Previous page')),
      Text('Page $page', style: Theme.of(context).textTheme.labelSmall),
      OutlinedButton(onPressed: next, child: const Text('Next page')),
    ],
  );
}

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
  const OwnerList({
    required this.children,
    this.storageKey,
    this.physics,
    super.key,
  });

  final List<Widget> children;
  final String? storageKey;
  final ScrollPhysics? physics;

  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, box) => ListView(
      key: storageKey == null ? null : PageStorageKey(storageKey),
      physics: physics,
      padding: EdgeInsets.symmetric(
        horizontal: box.maxWidth > 680 ? (box.maxWidth - 664) / 2 : 20,
        vertical: 16,
      ),
      children: children,
    ),
  );
}

class OwnerContentWidth extends StatelessWidget {
  const OwnerContentWidth({required this.child, super.key});

  final Widget child;

  @override
  Widget build(BuildContext context) => Align(
    alignment: Alignment.topCenter,
    child: ConstrainedBox(
      constraints: const BoxConstraints(maxWidth: 704),
      child: SizedBox(width: double.infinity, child: child),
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

String ownerSimLabel(int? slot) => slot == null ? 'SIM unknown' : 'SIM $slot';

String _relativeDate(BuildContext context, int timestamp) {
  final local = DateTime.fromMillisecondsSinceEpoch(timestamp);
  final now = DateTime.now();
  final material = MaterialLocalizations.of(context);
  if (DateUtils.isSameDay(local, now)) {
    return material.formatTimeOfDay(
      TimeOfDay.fromDateTime(local),
      alwaysUse24HourFormat: MediaQuery.alwaysUse24HourFormatOf(context),
    );
  }
  if (DateUtils.isSameDay(local, DateTime(now.year, now.month, now.day - 1))) {
    return 'Yesterday';
  }
  return local.year == now.year
      ? material.formatShortMonthDay(local)
      : material.formatCompactDate(local);
}

class OwnerSmsCard extends StatelessWidget {
  const OwnerSmsCard({
    super.key,
    required this.title,
    required this.preview,
    required this.timestamp,
    required this.slot,
    required this.unread,
    this.onTap,
    this.onLongPress,
    this.expanded = false,
    this.details,
    this.selection,
    this.actions,
  });

  final String title;
  final String preview;
  final int timestamp;
  final int? slot;
  final int unread;
  final VoidCallback? onTap;
  final VoidCallback? onLongPress;
  final bool expanded;
  final String? details;
  final Widget? selection;
  final Widget? actions;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final style = Theme.of(context).textTheme;
    return Padding(
      padding: const EdgeInsets.only(bottom: 6),
      child: Material(
        color: unread == 0 ? scheme.surface : scheme.surfaceContainerLow,
        borderRadius: BorderRadius.circular(16),
        clipBehavior: Clip.antiAlias,
        child: Row(
          children: [
            ?selection,
            Expanded(
              child: InkWell(
                onTap: onTap,
                onLongPress: onLongPress,
                child: Padding(
                  padding: const EdgeInsetsDirectional.fromSTEB(12, 11, 12, 11),
                  child: MergeSemantics(
                    child: LayoutBuilder(
                      builder: (context, box) => Row(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          if (box.maxWidth >= 260) ...[
                            CircleAvatar(
                              radius: 19,
                              backgroundColor: scheme.secondaryContainer,
                              foregroundColor: scheme.onSecondaryContainer,
                              child: const Icon(Icons.person_outline, size: 20),
                            ),
                            const SizedBox(width: 10),
                          ],
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Text(
                                  title,
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: style.titleSmall?.copyWith(
                                    fontWeight: unread == 0
                                        ? FontWeight.w500
                                        : FontWeight.w700,
                                  ),
                                ),
                                const SizedBox(height: 3),
                                Text(
                                  preview,
                                  maxLines: expanded ? null : 2,
                                  overflow: expanded
                                      ? null
                                      : TextOverflow.ellipsis,
                                  style: style.bodySmall?.copyWith(
                                    color: scheme.onSurfaceVariant,
                                  ),
                                ),
                                if (details case final text?)
                                  Padding(
                                    padding: const EdgeInsets.only(top: 3),
                                    child: Text(text, style: style.labelSmall),
                                  ),
                              ],
                            ),
                          ),
                          const SizedBox(width: 8),
                          ConstrainedBox(
                            constraints: BoxConstraints(
                              maxWidth: box.maxWidth * .42,
                            ),
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.end,
                              children: [
                                Text(
                                  _relativeDate(context, timestamp),
                                  textAlign: TextAlign.end,
                                  style: style.labelMedium,
                                ),
                                const SizedBox(height: 3),
                                Column(
                                  crossAxisAlignment: CrossAxisAlignment.end,
                                  children: [
                                    if (unread > 0)
                                      Semantics(
                                        label:
                                            '$unread unread ${unread == 1 ? 'message' : 'messages'}',
                                        excludeSemantics: true,
                                        child: DecoratedBox(
                                          decoration: BoxDecoration(
                                            color: scheme.primary,
                                            borderRadius: BorderRadius.circular(
                                              12,
                                            ),
                                          ),
                                          child: Padding(
                                            padding: const EdgeInsets.symmetric(
                                              horizontal: 6,
                                              vertical: 1,
                                            ),
                                            child: Text(
                                              '$unread',
                                              style: style.labelSmall?.copyWith(
                                                color: scheme.onPrimary,
                                              ),
                                            ),
                                          ),
                                        ),
                                      ),
                                    if (unread > 0) const SizedBox(height: 3),
                                    Text(
                                      ownerSimLabel(slot),
                                      textAlign: TextAlign.end,
                                      style: style.labelSmall?.copyWith(
                                        color: scheme.onSurfaceVariant,
                                      ),
                                    ),
                                  ],
                                ),
                              ],
                            ),
                          ),
                        ],
                      ),
                    ),
                  ),
                ),
              ),
            ),
            ?actions,
          ],
        ),
      ),
    );
  }
}
