import 'dart:async';

import 'package:flutter/services.dart';
import 'package:intl/intl.dart';
import 'package:material_ui/material_ui.dart';

import 'owner_foundation.g.dart';
import 'owner_widgets.dart';

class OwnerExpensesPage extends StatefulWidget {
  const OwnerExpensesPage({super.key});

  @override
  State<OwnerExpensesPage> createState() => _OwnerExpensesPageState();
}

enum _ExpenseFilter { all, debit, credit, review }

class _OwnerExpensesPageState extends State<OwnerExpensesPage> {
  final _api = OwnerExpensesApi();
  final _messaging = OwnerMessagingApi();
  late final AppLifecycleListener _lifecycle;
  late DateTimeRange _range;
  OwnerExpenseAudit? _report;
  bool? _readAllowed;
  bool _loading = true;
  bool _reviewing = false;
  int _revision = 0;
  DialogRoute<bool>? _parserDialog;
  MaterialPageRoute<void>? _receiptRoute;
  String? _sender;
  _ExpenseFilter _filter = _ExpenseFilter.all;

  DateTimeRange _recentDates() {
    final today = DateTime.now();
    return DateTimeRange(
      start: DateTime(today.year, today.month, today.day - 29),
      end: DateTime(today.year, today.month, today.day),
    );
  }

  @override
  void initState() {
    super.initState();
    _range = _recentDates();
    _lifecycle = AppLifecycleListener(onInactive: _hide, onResume: _load);
    unawaited(_load());
  }

  @override
  void dispose() {
    _lifecycle.dispose();
    _closeParser();
    _closeReceipt();
    super.dispose();
  }

  void _closeParser() {
    final dialog = _parserDialog;
    _parserDialog = null;
    if (dialog == null) return;
    scheduleMicrotask(() {
      if (dialog.isActive) dialog.navigator?.removeRoute(dialog);
    });
  }

  void _closeReceipt() {
    final route = _receiptRoute;
    _receiptRoute = null;
    if (route == null) return;
    scheduleMicrotask(() {
      if (route.isActive) route.navigator?.removeRoute(route);
    });
  }

  void _hide() {
    _revision++;
    _closeParser();
    _closeReceipt();
    setState(() {
      _report = null;
      _readAllowed = null;
      _sender = null;
      _loading = true;
      _reviewing = false;
    });
  }

  Future<void> _load() async {
    final revision = ++_revision;
    final range = _range;
    setState(() {
      _loading = true;
      _report = null;
      _reviewing = false;
    });
    bool? readAllowed;
    OwnerExpenseAudit? report;
    try {
      readAllowed = (await _messaging.inspect())?.readGranted;
      if (mounted && revision == _revision && readAllowed == true) {
        final end = DateTime(
          range.end.year,
          range.end.month,
          range.end.day + 1,
        );
        report = await _api.audit(
          range.start.millisecondsSinceEpoch,
          end.millisecondsSinceEpoch,
        );
      }
    } on PlatformException {
      // Native capability and provider errors clear the displayed audit.
    }
    if (!mounted || revision != _revision) return;
    setState(() {
      _readAllowed = readAllowed;
      _report = report;
      if (report == null ||
          !report.entries.any((row) => row.sender == _sender)) {
        _sender = null;
      }
      _loading = false;
    });
  }

  Future<void> _requestAccess() async {
    try {
      if (await _messaging.requestReadAccess()) return;
    } on PlatformException {
      // Recheck the permission state when Android could not open the prompt.
    }
    if (mounted) await _load();
  }

  Future<void> _selectDates() async {
    final today = DateTime.now();
    final dates = await showDateRangePicker(
      context: context,
      firstDate: DateTime(today.year, today.month, today.day - 364),
      lastDate: DateTime(today.year, today.month, today.day),
      initialDateRange: _range,
    );
    if (!mounted || dates == null) return;
    _range = dates;
    await _load();
  }

  Future<void> _openReceipt(OwnerExpenseEntry entry) async {
    if (_receiptRoute != null) return;
    final details = _receiptDetails(entry, _revision);
    final route = MaterialPageRoute<void>(
      builder: (_) => _ExpenseReceiptPage(
        entry: entry,
        details: details,
        onAddParser: _needsReview(entry) ? () => _review(entry) : null,
      ),
    );
    _receiptRoute = route;
    await Navigator.of(context).push(route);
    if (identical(_receiptRoute, route)) _receiptRoute = null;
  }

  Future<OwnerExpenseDetails?> _receiptDetails(
    OwnerExpenseEntry entry,
    int revision,
  ) async {
    OwnerExpenseDetails? details;
    try {
      details = await _api.details(entry.rowId, entry.receivedAt);
    } on PlatformException {
      // The receipt can become unavailable while the page is opening.
    }
    if (!mounted || revision != _revision) return null;
    if (details == null) unawaited(_load());
    return details;
  }

  Future<void> _review(OwnerExpenseEntry entry) async {
    if (_reviewing) return;
    final revision = _revision;
    setState(() => _reviewing = true);
    try {
      final body = await _api.review(entry.rowId, entry.receivedAt);
      if (!mounted || revision != _revision) return;
      if (body == null) {
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(content: Text('This receipt is no longer available.')),
        );
        _closeReceipt();
        await _load();
        return;
      }
      final dialog = DialogRoute<bool>(
        context: context,
        builder: (_) => _ExpenseParserDialog(
          sender: entry.sender,
          body: body,
          preview: (rule) => _api.preview(entry.rowId, entry.receivedAt, rule),
          save: (rule) => _api.saveRule(entry.rowId, entry.receivedAt, rule),
        ),
      );
      _parserDialog = dialog;
      final saved = await Navigator.of(context).push(dialog);
      if (identical(_parserDialog, dialog)) _parserDialog = null;
      if (mounted && revision == _revision && saved == true) {
        _closeReceipt();
        await _load();
      }
    } on PlatformException {
      if (!mounted || revision != _revision) return;
      _closeReceipt();
      await _load();
    } finally {
      if (mounted && revision == _revision) {
        setState(() => _reviewing = false);
      }
    }
  }

  bool _matches(OwnerExpenseEntry entry) => switch (_filter) {
    _ExpenseFilter.all => true,
    _ExpenseFilter.debit => entry.direction == OwnerExpenseDirection.debit,
    _ExpenseFilter.credit => entry.direction == OwnerExpenseDirection.credit,
    _ExpenseFilter.review => entry.direction == null,
  };

  @override
  Widget build(BuildContext context) {
    final report = _report;
    final entries = report?.entries ?? const <OwnerExpenseEntry>[];
    final senders = entries.map((entry) => entry.sender).toSet().toList()
      ..sort();
    final selected = entries
        .where((entry) => _sender == null || entry.sender == _sender)
        .toList(growable: false);
    final rows = selected.where(_matches).toList(growable: false);
    return Scaffold(
      appBar: AppBar(title: const Text('Expenses')),
      body: SafeArea(
        child: OwnerContentWidth(
          child: RefreshIndicator(
            onRefresh: _load,
            child: ListView.builder(
              physics: const AlwaysScrollableScrollPhysics(),
              padding: const EdgeInsets.fromLTRB(16, 12, 16, 20),
              itemCount: rows.length + 1,
              itemBuilder: (context, index) {
                if (index == 0) {
                  return _overview(report, senders, selected, rows);
                }
                final entry = rows[index - 1];
                return _ExpenseCard(
                  entry: entry,
                  onTap: () => _openReceipt(entry),
                );
              },
            ),
          ),
        ),
      ),
    );
  }

  Widget _overview(
    OwnerExpenseAudit? report,
    List<String> senders,
    List<OwnerExpenseEntry> selected,
    List<OwnerExpenseEntry> rows,
  ) {
    final dates = MaterialLocalizations.of(context);
    var credits = 0;
    var debits = 0;
    for (final entry in selected) {
      final amount = entry.minorUnits;
      if (amount == null) continue;
      switch (entry.direction) {
        case OwnerExpenseDirection.credit:
          credits += amount;
        case OwnerExpenseDirection.debit:
          debits += amount;
        case null:
          break;
      }
    }
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        if (_loading) const LinearProgressIndicator(),
        if (!_loading && _readAllowed == false)
          OwnerPanel(
            children: [
              const Text('Allow Android SMS access to review receipts.'),
              const SizedBox(height: 8),
              FilledButton(
                onPressed: _requestAccess,
                child: const Text('Allow SMS access'),
              ),
            ],
          )
        else if (!_loading && report == null)
          const Text('Could not read receipts. Pull down to try again.'),
        if (report != null) ...[
          OutlinedButton.icon(
            onPressed: _selectDates,
            icon: const Icon(Icons.date_range_outlined),
            label: Text(
              '${dates.formatShortDate(_range.start)} – ${dates.formatShortDate(_range.end)}',
            ),
          ),
          if (report.truncated)
            const Padding(
              padding: EdgeInsets.symmetric(vertical: 8),
              child: Text(
                'This date range has more messages than can be audited at once. Choose a shorter range for complete totals.',
              ),
            ),
          OwnerPanel(
            children: [
              _ExpenseTotal(
                label: 'Credits',
                amount: credits,
                direction: OwnerExpenseDirection.credit,
              ),
              _ExpenseTotal(
                label: 'Debits',
                amount: debits,
                direction: OwnerExpenseDirection.debit,
              ),
              const Divider(),
              _ExpenseTotal(label: 'Net', amount: credits - debits),
            ],
          ),
          if (senders.length > 1)
            DropdownButtonFormField<String>(
              initialValue: _sender ?? '',
              isExpanded: true,
              decoration: const InputDecoration(labelText: 'Sender'),
              items: [
                const DropdownMenuItem(value: '', child: Text('All senders')),
                for (final sender in senders)
                  DropdownMenuItem(value: sender, child: Text(sender)),
              ],
              onChanged: (sender) =>
                  setState(() => _sender = sender == '' ? null : sender),
            ),
          if (selected.isNotEmpty)
            Wrap(
              spacing: 8,
              runSpacing: 4,
              children: [
                for (final (filter, label) in const [
                  (_ExpenseFilter.all, 'All'),
                  (_ExpenseFilter.debit, 'Debits'),
                  (_ExpenseFilter.credit, 'Credits'),
                  (_ExpenseFilter.review, 'Needs review'),
                ])
                  ChoiceChip(
                    label: Text(label),
                    selected: filter == _filter,
                    onSelected: (_) => setState(() => _filter = filter),
                  ),
              ],
            ),
          if (rows.isEmpty)
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 16),
              child: Text(
                selected.isEmpty
                    ? 'No receipts found for these dates.'
                    : 'No receipts match these filters.',
              ),
            ),
        ],
      ],
    );
  }
}

String _money(BuildContext context, int minorUnits) {
  final locale = Localizations.localeOf(context).toLanguageTag();
  return 'ETB ${NumberFormat('#,##0.00', locale).format(minorUnits / 100)}';
}

bool _needsReview(OwnerExpenseEntry entry) =>
    entry.minorUnits == null || entry.direction == null;

String _providerName(String sender) => switch (sender.trim().toUpperCase()) {
  '127' || 'TELEBIRR' => 'Telebirr',
  'CBE' || 'COMMERCIAL BANK OF ETHIOPIA' => 'CBE',
  _ => sender,
};

String _receiptType(OwnerExpenseEntry entry) {
  if (_needsReview(entry)) return 'Needs review';
  return entry.transactionKind ??
      (entry.direction == OwnerExpenseDirection.credit ? 'Credit' : 'Debit');
}

String _signedAmount(BuildContext context, OwnerExpenseEntry entry) {
  final sign = entry.direction == OwnerExpenseDirection.credit ? '+' : '−';
  return '$sign ${_money(context, entry.minorUnits!)}';
}

(Color, IconData) _directionStyle(
  BuildContext context,
  OwnerExpenseDirection? direction,
) {
  final theme = Theme.of(context);
  final dark = theme.brightness == Brightness.dark;
  return switch (direction) {
    OwnerExpenseDirection.credit => (
      dark ? const Color(0xFF89DBCC) : const Color(0xFF17685C),
      Icons.south_west,
    ),
    OwnerExpenseDirection.debit => (
      dark ? const Color(0xFFFFC48F) : const Color(0xFF8B4513),
      Icons.north_east,
    ),
    null => (theme.colorScheme.onSurfaceVariant, Icons.receipt_long_outlined),
  };
}

String _listDate(BuildContext context, int timestamp) {
  final date = DateTime.fromMillisecondsSinceEpoch(timestamp);
  final material = MaterialLocalizations.of(context);
  if (DateUtils.isSameDay(date, DateTime.now())) {
    return material.formatTimeOfDay(
      TimeOfDay.fromDateTime(date),
      alwaysUse24HourFormat: MediaQuery.alwaysUse24HourFormatOf(context),
    );
  }
  return material.formatShortDate(date);
}

class _ExpenseCard extends StatelessWidget {
  const _ExpenseCard({required this.entry, required this.onTap});

  final OwnerExpenseEntry entry;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final review = _needsReview(entry);
    final (color, icon) = _directionStyle(context, entry.direction);
    final type = _receiptType(entry);
    final title = entry.counterparty ?? type;
    final provider = _providerName(entry.sender);
    final labelStyle = theme.textTheme.labelMedium?.copyWith(
      color: theme.colorScheme.onSurfaceVariant,
    );
    final description = Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          title,
          maxLines: 2,
          overflow: TextOverflow.ellipsis,
          style: theme.textTheme.titleSmall,
        ),
        Text(title == type ? provider : '$provider · $type', style: labelStyle),
      ],
    );
    final date = Text(_listDate(context, entry.receivedAt), style: labelStyle);
    final amount = review
        ? null
        : Text(
            _signedAmount(context, entry),
            textAlign: TextAlign.end,
            style: theme.textTheme.titleSmall?.copyWith(color: color),
          );
    return Card(
      elevation: 0,
      color: theme.colorScheme.surfaceContainerLow,
      margin: const EdgeInsets.only(bottom: 6),
      clipBehavior: Clip.antiAlias,
      child: InkWell(
        onTap: onTap,
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
          child: MergeSemantics(
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                CircleAvatar(
                  radius: 16,
                  foregroundColor: color,
                  backgroundColor: Color.alphaBlend(
                    color.withValues(alpha: .14),
                    theme.colorScheme.surfaceContainerLow,
                  ),
                  child: Icon(icon, size: 19),
                ),
                const SizedBox(width: 10),
                Expanded(
                  child: LayoutBuilder(
                    builder: (context, box) {
                      if (box.maxWidth <
                          MediaQuery.textScalerOf(context).scale(225)) {
                        return Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            description,
                            const SizedBox(height: 4),
                            Wrap(
                              spacing: 8,
                              runSpacing: 2,
                              children: [?amount, date],
                            ),
                          ],
                        );
                      }
                      return Row(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Expanded(flex: 3, child: description),
                          const SizedBox(width: 8),
                          Expanded(
                            flex: 2,
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.end,
                              children: [?amount, date],
                            ),
                          ),
                        ],
                      );
                    },
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

class _ExpenseReceiptPage extends StatelessWidget {
  const _ExpenseReceiptPage({
    required this.entry,
    required this.details,
    required this.onAddParser,
  });

  final OwnerExpenseEntry entry;
  final Future<OwnerExpenseDetails?> details;
  final VoidCallback? onAddParser;

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('Receipt details')),
      body: SafeArea(
        child: OwnerContentWidth(
          child: FutureBuilder<OwnerExpenseDetails?>(
            future: details,
            builder: (context, snapshot) {
              if (snapshot.connectionState != ConnectionState.done) {
                return const Center(
                  child: CircularProgressIndicator(
                    semanticsLabel: 'Loading receipt',
                  ),
                );
              }
              final receipt = snapshot.data;
              if (receipt == null) {
                return const Center(
                  child: Padding(
                    padding: EdgeInsets.all(16),
                    child: Text('This receipt is no longer available.'),
                  ),
                );
              }
              return _receipt(context, receipt);
            },
          ),
        ),
      ),
    );
  }

  Widget _receipt(BuildContext context, OwnerExpenseDetails receipt) {
    final theme = Theme.of(context);
    final (color, icon) = _directionStyle(context, entry.direction);
    final fields = <(String, String)>[
      if (receipt.feeMinorUnits case final fee?) ('Fees', _money(context, fee)),
      if (receipt.balanceMinorUnits case final balance?)
        ('Balance', _money(context, balance)),
      if (receipt.reference case final reference?) ('Reference', reference),
    ];
    return ListView(
      padding: const EdgeInsets.fromLTRB(16, 8, 16, 24),
      children: [
        OwnerPanel(
          children: [
            Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Icon(icon, color: color),
                const SizedBox(width: 10),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      if (!_needsReview(entry))
                        Text(
                          _signedAmount(context, entry),
                          style: theme.textTheme.headlineSmall?.copyWith(
                            color: color,
                          ),
                        ),
                      Text(
                        _receiptType(entry),
                        style: theme.textTheme.titleMedium,
                      ),
                    ],
                  ),
                ),
              ],
            ),
            const SizedBox(height: 8),
            Text(
              '${_providerName(entry.sender)} · ${context.localTime(entry.receivedAt)}',
            ),
            if (onAddParser != null) ...[
              const SizedBox(height: 12),
              FilledButton.tonal(
                onPressed: onAddParser,
                child: const Text('Add parser'),
              ),
            ],
          ],
        ),
        _ReceiptFields(
          title: 'From',
          values: [
            if (receipt.fromName case final name?) ('Name', name),
            if (receipt.fromPhone case final phone?) ('Phone', phone),
            if (receipt.fromAccount case final account?) ('Account', account),
          ],
        ),
        _ReceiptFields(
          title: 'To',
          values: [
            if (receipt.toName case final name?) ('Name', name),
            if (receipt.toPhone case final phone?) ('Phone', phone),
            if (receipt.toAccount case final account?) ('Account', account),
          ],
        ),
        _ReceiptFields(title: 'Transaction information', values: fields),
        Card(
          elevation: 0,
          clipBehavior: Clip.antiAlias,
          margin: EdgeInsets.zero,
          child: ExpansionTile(
            title: const Text('Original SMS'),
            expandedCrossAxisAlignment: CrossAxisAlignment.start,
            childrenPadding: const EdgeInsets.fromLTRB(16, 0, 16, 16),
            children: [Text(receipt.originalSms)],
          ),
        ),
      ],
    );
  }
}

class _ReceiptFields extends StatelessWidget {
  const _ReceiptFields({required this.title, required this.values});

  final String title;
  final List<(String, String)> values;

  @override
  Widget build(BuildContext context) {
    if (values.isEmpty) return const SizedBox.shrink();
    final theme = Theme.of(context);
    return OwnerPanel(
      children: [
        Semantics(
          header: true,
          child: Text(title, style: theme.textTheme.titleMedium),
        ),
        for (final (label, value) in values)
          Padding(
            padding: const EdgeInsets.only(top: 8),
            child: Text.rich(
              TextSpan(
                children: [
                  TextSpan(
                    text: '$label  ',
                    style: TextStyle(color: theme.colorScheme.onSurfaceVariant),
                  ),
                  TextSpan(text: value),
                ],
              ),
            ),
          ),
      ],
    );
  }
}

class _ExpenseTotal extends StatelessWidget {
  const _ExpenseTotal({
    required this.label,
    required this.amount,
    this.direction,
  });

  final String label;
  final int amount;
  final OwnerExpenseDirection? direction;

  @override
  Widget build(BuildContext context) {
    final (color, icon) = _directionStyle(context, direction);
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 4),
      child: Row(
        children: [
          if (direction != null) ...[
            Icon(icon, size: 18, color: color),
            const SizedBox(width: 8),
          ],
          Expanded(child: Text(label)),
          Flexible(
            child: Text(
              _money(context, amount),
              textAlign: TextAlign.end,
              style: Theme.of(context).textTheme.titleSmall
                  ?.copyWith(color: direction == null ? null : color),
            ),
          ),
        ],
      ),
    );
  }
}

class _ExpenseParserDialog extends StatefulWidget {
  const _ExpenseParserDialog({
    required this.sender,
    required this.body,
    required this.preview,
    required this.save,
  });

  final String sender;
  final String body;
  final Future<int?> Function(OwnerExpenseRule) preview;
  final Future<bool> Function(OwnerExpenseRule) save;

  @override
  State<_ExpenseParserDialog> createState() => _ExpenseParserDialogState();
}

class _ExpenseParserDialogState extends State<_ExpenseParserDialog> {
  final _prefix = TextEditingController();
  final _suffix = TextEditingController();
  OwnerExpenseDirection _direction = OwnerExpenseDirection.debit;
  OwnerExpenseRule? _verified;
  int? _amount;
  bool _working = false;
  String? _error;

  @override
  void dispose() {
    _prefix.dispose();
    _suffix.dispose();
    super.dispose();
  }

  void _clearPreview() {
    _verified = null;
    _amount = null;
    _error = null;
  }

  Future<void> _preview() async {
    final rule = OwnerExpenseRule(
      prefix: _prefix.text,
      suffix: _suffix.text,
      direction: _direction,
    );
    setState(() {
      _clearPreview();
      _working = true;
    });
    int? amount;
    try {
      amount = await widget.preview(rule);
    } on PlatformException {
      // A stale or unavailable receipt cannot be used for a parser rule.
    }
    if (!mounted) return;
    setState(() {
      _working = false;
      _verified = amount == null ? null : rule;
      _amount = amount;
      if (amount == null) {
        _error = 'The rule could not identify one ETB amount.';
      }
    });
  }

  Future<void> _save() async {
    final rule = _verified;
    if (rule == null) return;
    setState(() => _working = true);
    var saved = false;
    try {
      saved = await widget.save(rule);
    } on PlatformException {
      // Keep the dialog open to show the failed save.
    }
    if (!mounted) return;
    if (saved) {
      Navigator.of(context).pop(true);
    } else {
      setState(() {
        _working = false;
        _error = 'Could not save this parser rule.';
      });
    }
  }

  @override
  Widget build(BuildContext context) => AlertDialog(
    scrollable: true,
    title: const Text('Add parser'),
    content: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(widget.sender),
        const SizedBox(height: 8),
        SelectableText(widget.body),
        const SizedBox(height: 12),
        const Text('Enter the exact text before and after the ETB amount.'),
        const SizedBox(height: 8),
        TextField(
          controller: _prefix,
          enabled: !_working,
          onChanged: (_) => setState(_clearPreview),
          maxLength: 80,
          decoration: const InputDecoration(labelText: 'Text before amount'),
        ),
        TextField(
          controller: _suffix,
          enabled: !_working,
          onChanged: (_) => setState(_clearPreview),
          maxLength: 80,
          decoration: const InputDecoration(labelText: 'Text after amount'),
        ),
        DropdownButtonFormField<OwnerExpenseDirection>(
          initialValue: _direction,
          decoration: const InputDecoration(labelText: 'Transaction type'),
          items: const [
            DropdownMenuItem(
              value: OwnerExpenseDirection.debit,
              child: Text('Debit'),
            ),
            DropdownMenuItem(
              value: OwnerExpenseDirection.credit,
              child: Text('Credit'),
            ),
          ],
          onChanged: _working
              ? null
              : (direction) => setState(() {
                  _direction = direction!;
                  _clearPreview();
                }),
        ),
        if (_amount case final amount?)
          Semantics(liveRegion: true, child: Text(_money(context, amount))),
        if (_error case final error?)
          Semantics(liveRegion: true, child: Text(error)),
      ],
    ),
    actions: [
      TextButton(
        onPressed: _working ? null : () => Navigator.of(context).pop(),
        child: const Text('Cancel'),
      ),
      OutlinedButton(
        onPressed: _working ? null : _preview,
        child: const Text('Preview'),
      ),
      FilledButton(
        onPressed: _working || _verified == null ? null : _save,
        child: const Text('Save parser'),
      ),
    ],
  );
}
