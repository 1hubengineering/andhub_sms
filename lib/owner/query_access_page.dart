import 'dart:async';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'owner_foundation.g.dart';
import 'owner_widgets.dart';
import 'sender_scope_picker.dart';

extension on QueryClient {
  String get label => switch (this) {
    QueryClient.expenses => 'Expenses',
    QueryClient.reconciliation => 'Reconciliation',
    QueryClient.rest => 'REST',
    QueryClient.mcp => 'MCP',
  };

  bool get network => this == QueryClient.rest || this == QueryClient.mcp;
}

class QueryAccessPage extends StatefulWidget {
  const QueryAccessPage({this.onTrialArmed, super.key});

  final VoidCallback? onTrialArmed;

  @override
  State<QueryAccessPage> createState() => _QueryAccessPageState();
}

class _QueryAccessPageState extends State<QueryAccessPage>
    with WidgetsBindingObserver {
  final _api = OwnerQueryApi();
  final _grants = <QueryClient, QueryScope?>{};
  final _tokens = <QueryClient, String>{};
  final _timers = <QueryClient, Timer>{};
  InboxQueryStatus? _inbox;
  String? _error;
  bool _busy = false;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    unawaited(_run(_refresh));
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (!mounted) return;
    if (state == AppLifecycleState.resumed) {
      if (_inbox != null) unawaited(_run(_refresh));
      return;
    }
    setState(_clearTokens);
  }

  void _clearTokens() {
    for (final timer in _timers.values) {
      timer.cancel();
    }
    _timers.clear();
    _tokens.clear();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _clearTokens();
    unawaited(_api.stop().catchError((Object _) {}));
    super.dispose();
  }

  Future<void> _refresh() async {
    _inbox = await _api.inboxStatus();
    for (final client in _clients) {
      _grants[client] = await _api.inspect(client);
    }
  }

  Iterable<QueryClient> get _clients => _inbox?.beta == true
      ? const [QueryClient.expenses]
      : QueryClient.values.where((client) => _inbox == null || !client.network);

  Future<void> _run(Future<void> Function() action) async {
    if (_busy) return;
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      await action();
    } on PlatformException catch (error) {
      _error = error.message ?? 'Query access is unavailable.';
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _edit(QueryClient client) async {
    await showDialog<bool>(
      context: context,
      builder: (_) => QueryGrantReview(
        client: client,
        existing: _grants[client],
        inbox: _inbox,
      ),
    );
    await _refresh();
  }

  Future<void> _issue(QueryClient client) async {
    final lease = await _api.issueToken(client);
    if (!mounted) return;
    _tokens[client] = lease.bearer;
    _timers.remove(client)?.cancel();
    _timers[client] = Timer(Duration(milliseconds: lease.durationMillis), () {
      if (mounted) setState(() => _tokens.remove(client));
    });
  }

  Future<void> _revoke(QueryClient client) async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: Text('Revoke ${client.label} access?'),
        content: const Text(
          'This client will need a new grant to read messages.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('Cancel'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(context, true),
            child: Text('Revoke ${client.label}'),
          ),
        ],
      ),
    );
    if (confirmed != true) return;
    await _api.revoke(client);
    _tokens.remove(client);
    _timers.remove(client)?.cancel();
    await _refresh();
  }

  @override
  Widget build(BuildContext context) => OwnerList(
    children: [
      if (_inbox case final inbox?)
        OwnerPanel(
          children: [
            OwnerHeading(
              inbox.beta == true
                  ? 'Read-only Android beta'
                  : 'Android inbox trial',
            ),
            Text(
              inbox.beta == true
                  ? 'Pair from the Expenses app. Choose exact senders and which incoming SMS fields to share. Only supported message formats are available.'
                  : 'Pair from the sample app. Only generated test messages are available during the trial.',
            ),
            if (!inbox.readGranted || !inbox.simGranted) ...[
              FilledButton(
                onPressed: _busy
                    ? null
                    : () => _run(_api.requestInboxPermissions),
                child: const Text('Allow SMS and SIM access'),
              ),
              TextButton(
                onPressed: _busy ? null : () => _run(_refresh),
                child: const Text('Refresh permissions'),
              ),
            ] else if (inbox.beta == true)
              const Text('SMS and SIM access allowed')
            else if (inbox.tag case final tag?) ...[
              Text('Trial ends ${context.localTime(inbox.until!)}'),
              SelectableText('$tag payment A'),
              SelectableText('$tag payment B'),
              SelectableText('$tag verification 824163'),
            ] else
              FilledButton(
                onPressed: _busy
                    ? null
                    : () => _run(() async {
                        await _api.armInbox();
                        await _refresh();
                        if (mounted) widget.onTrialArmed?.call();
                      }),
                child: const Text('Arm inbox trial'),
              ),
          ],
        )
      else
        const Text(
          'Synthetic SMS only. Start Android pairing from the sample app. REST and MCP use localhost.',
        ),
      if (_error case final message?) Text(message),
      for (final client in _clients)
        OwnerPanel(
          children: [
            OwnerHeading(_grants[client]?.label ?? client.label),
            Text(_grants[client] == null ? 'Unpaired' : 'Access approved'),
            if (client.network || _grants[client] != null)
              TextButton(
                onPressed: _busy ? null : () => _run(() => _edit(client)),
                child: Text(
                  _grants[client] == null
                      ? 'Add ${client.label} client'
                      : 'Edit ${client.label} access',
                ),
              ),
            if (_grants[client] != null) ...[
              if (client.network)
                TextButton(
                  onPressed: _busy ? null : () => _run(() => _issue(client)),
                  child: Text('Issue ${client.label} token'),
                ),
              TextButton(
                onPressed: _busy ? null : () => _run(() => _revoke(client)),
                child: Text('Revoke ${client.label} access'),
              ),
            ],
            if (_tokens[client] case final token?)
              SelectableText('${client.label} Bearer $token'),
          ],
        ),
      if (_tokens.isNotEmpty)
        OutlinedButton(
          onPressed: _busy
              ? null
              : () => _run(() async {
                  await _api.stop();
                  _clearTokens();
                }),
          child: const Text('Stop query preview'),
        ),
    ],
  );
}

class QueryGrantReview extends StatefulWidget {
  const QueryGrantReview({
    required this.client,
    this.request,
    this.existing,
    this.inbox,
    super.key,
  });
  final QueryClient client;
  final QueryReview? request;
  final QueryScope? existing;
  final InboxQueryStatus? inbox;

  @override
  State<QueryGrantReview> createState() => _QueryGrantReviewState();
}

class _QueryGrantReviewState extends State<QueryGrantReview> {
  QueryScope? get _proposal => widget.request?.proposed;
  bool get _beta => widget.inbox?.beta == true;
  bool get _trial => widget.inbox != null && !_beta;

  List<int> get _availableSims => (widget.inbox?.slots ?? [1, 2])
      .where((slot) => _proposal?.sims.contains(slot) ?? true)
      .toList();

  List<String> _defaults(List<String> values, List<String>? requested) =>
      values.where((value) => requested?.contains(value) ?? true).toList();

  late final QueryScope _draft = switch (widget.existing) {
    final scope? => QueryScope(
      label: scope.label,
      allSenders: scope.allSenders,
      senders: [...scope.senders],
      sims: scope.sims
          .where((slot) => widget.inbox?.slots.contains(slot) ?? true)
          .toList(),
      directions: [...scope.directions],
      fields: [...scope.fields],
      operations: [...scope.operations],
      verification: scope.verification,
      from: scope.from,
      until: scope.until,
    ),
    null => QueryScope(
      label: '${widget.client.label} client',
      allSenders: false,
      senders: [],
      sims: _availableSims,
      directions: _defaults(['INBOX'], _proposal?.directions),
      fields: _defaults(['PEER', 'OBSERVED_AT'], _proposal?.fields),
      operations: _defaults(['LIST', 'DETAIL'], _proposal?.operations),
      verification: false,
      from: _proposal?.from,
      until: _proposal?.until,
    ),
  };
  late final TextEditingController _name = TextEditingController(
    text: _draft.label,
  );
  String? _error;
  bool _busy = false;
  bool _senderEntryPending = false;

  @override
  void dispose() {
    _name.dispose();
    super.dispose();
  }

  Future<void> _save() async {
    setState(() => _busy = true);
    try {
      if (_trial) {
        _draft.from = null;
        _draft.until = null;
      }
      await OwnerQueryApi().approve(
        widget.client,
        _draft..label = _name.text,
        widget.request?.id,
      );
      if (mounted) Navigator.pop(context, true);
    } on PlatformException catch (error) {
      if (mounted) {
        setState(() {
          _busy = false;
          _error = error.message ?? 'Could not save the grant.';
        });
      }
    }
  }

  Future<void> _dates() async {
    final utc = DateTime.now().toUtc();
    final now = _beta ? DateTime(utc.year, utc.month, utc.day) : DateTime.now();
    final range = await showDateRangePicker(
      context: context,
      firstDate: _beta
          ? DateTime(now.year, now.month, now.day - 29)
          : DateTime(1970),
      lastDate: now,
    );
    if (range == null || !mounted) return;
    setState(() {
      _draft.from = DateTime.utc(
        range.start.year,
        range.start.month,
        range.start.day,
      ).millisecondsSinceEpoch;
      _draft.until = DateTime.utc(
        range.end.year,
        range.end.month,
        range.end.day + 1,
      ).millisecondsSinceEpoch;
    });
  }

  Widget _pick<T>(
    List<T> values,
    T value,
    String label, {
    String? details,
    List<T>? requested,
  }) => CheckboxListTile(
    title: Text(label),
    subtitle: details == null ? null : Text(details),
    value: values.contains(value),
    onChanged: _busy || (requested != null && !requested.contains(value))
        ? null
        : (checked) => setState(() {
            if (checked == true) {
              values.add(value);
            } else {
              values.remove(value);
            }
          }),
  );

  @override
  Widget build(BuildContext context) {
    final draft = _draft;
    final requested = _proposal;
    return AlertDialog(
      title: Text('Review ${widget.client.label} access'),
      content: SingleChildScrollView(
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            if (widget.request case final request?) ...[
              Text(request.packageName),
              Text(
                'Signing certificate ${request.signer}',
                style: Theme.of(context).textTheme.bodySmall,
              ),
              if (requested == null)
                const Text(
                  'The app requests read access. Choose which messages it may receive.',
                )
              else
                Text('Requested access\n${_describeScope(context, requested)}'),
            ],
            if (widget.client.network)
              TextField(
                controller: _name,
                maxLength: 60,
                decoration: const InputDecoration(labelText: 'Connection name'),
              ),
            if (!_beta)
              SwitchListTile(
                title: const Text('All senders'),
                value: draft.allSenders,
                onChanged: _busy || requested?.allSenders == false
                    ? null
                    : (value) => setState(() => draft.allSenders = value),
              ),
            if (widget.inbox == null) ...[
              if (!draft.allSenders) ...[
                _pick(
                  draft.senders,
                  'BANK-A',
                  'Bank A',
                  requested: requested?.allSenders == false
                      ? requested?.senders
                      : null,
                ),
                _pick(
                  draft.senders,
                  'WALLET-B',
                  'Wallet B',
                  requested: requested?.allSenders == false
                      ? requested?.senders
                      : null,
                ),
              ],
            ] else
              Visibility(
                visible: !draft.allSenders,
                maintainState: true,
                child: SenderScopePicker(
                  initial: draft.senders,
                  requested: requested?.allSenders == false
                      ? requested?.senders
                      : null,
                  enabled: !_busy,
                  onChanged: (senders) =>
                      setState(() => draft.senders = senders),
                  onEntryPending: (pending) =>
                      setState(() => _senderEntryPending = pending),
                ),
              ),
            for (final slot in _availableSims)
              _pick(draft.sims, slot, 'SIM $slot'),
            if (widget.inbox == null) ...[
              _pick(
                draft.directions,
                'INBOX',
                'Incoming messages',
                requested: requested?.directions,
              ),
              _pick(
                draft.directions,
                'SENT',
                'Sent messages',
                requested: requested?.directions,
              ),
            ] else
              Text(
                _beta
                    ? 'Incoming messages'
                    : 'Incoming messages during the active trial',
              ),
            if (!_trial) ...[
              TextButton(
                onPressed: _busy ? null : _dates,
                child: Text(
                  draft.from == null
                      ? 'Dates · Last 30 UTC calendar days'
                      : 'Dates · ${context.localTime(draft.from!)} to ${context.localTime(draft.until!)}',
                ),
              ),
              if (draft.from != null && requested?.from == null)
                TextButton(
                  onPressed: _busy
                      ? null
                      : () => setState(() {
                          draft.from = null;
                          draft.until = null;
                        }),
                  child: const Text('Use last 30 days'),
                ),
            ],
            _pick(draft.fields, 'PEER', 'Sender', requested: requested?.fields),
            _pick(
              draft.fields,
              'OBSERVED_AT',
              'Date',
              requested: requested?.fields,
            ),
            _pick(
              draft.fields,
              'DIRECTION',
              'Direction',
              requested: requested?.fields,
            ),
            _pick(
              draft.fields,
              'SUBSCRIPTION',
              'SIM in results',
              requested: requested?.fields,
            ),
            _pick(
              draft.fields,
              'BODY',
              'Message text',
              requested: requested?.fields,
            ),
            SwitchListTile(
              title: const Text('Include verification codes'),
              subtitle: const Text(
                'Shares the full original verification message from approved senders until you turn it off.',
              ),
              value: draft.verification,
              onChanged: _busy || requested?.verification == false
                  ? null
                  : (value) => setState(() => draft.verification = value),
            ),
            ExpansionTile(
              title: const Text('Allowed queries'),
              children: [
                _pick(
                  draft.operations,
                  'LIST',
                  'Browse history',
                  requested: requested?.operations,
                ),
                _pick(
                  draft.operations,
                  'DETAIL',
                  'Look up by message ID',
                  requested: requested?.operations,
                ),
                _pick(
                  draft.operations,
                  'SEARCH',
                  'Search message text',
                  requested: requested?.operations,
                ),
              ],
            ),
            Text(
              'Access you will share\n${_describeScope(context, draft)}\nThe app may keep information it receives.',
            ),
            if (_error case final message?) Text(message),
          ],
        ),
      ),
      actions: [
        TextButton(
          onPressed: _busy ? null : () => Navigator.pop(context, false),
          child: const Text('Decline'),
        ),
        FilledButton(
          onPressed:
              _busy ||
                  (!draft.allSenders && _senderEntryPending) ||
                  (!draft.allSenders && draft.senders.isEmpty) ||
                  draft.sims.isEmpty ||
                  draft.directions.isEmpty ||
                  draft.operations.isEmpty
              ? null
              : _save,
          child: const Text('Allow selected access'),
        ),
      ],
    );
  }

  String _describeScope(BuildContext context, QueryScope value) {
    const labels = {
      'INBOX': 'Incoming',
      'SENT': 'Sent',
      'PEER': 'sender',
      'OBSERVED_AT': 'date',
      'DIRECTION': 'direction',
      'SUBSCRIPTION': 'SIM',
      'BODY': 'message text',
      'LIST': 'browse',
      'DETAIL': 'lookup',
      'SEARCH': 'search',
    };
    String display(List<String> keys) => keys.isEmpty
        ? 'None'
        : keys.map((key) => labels[key] ?? key).join(', ');
    final period = _trial
        ? 'Active inbox trial'
        : value.from == null
        ? '30 UTC calendar days'
        : '${context.localTime(value.from!)} to ${context.localTime(value.until!)}';
    return '${value.allSenders ? "All senders" : display(value.senders)} · '
        '${value.sims.map((slot) => "SIM $slot").join(", ")} · ${display(value.directions)} · $period\n'
        'Fields ${display(value.fields)} · Queries ${display(value.operations)}\n'
        '${value.verification ? "Full verification-message text" : "Verification messages hidden"}';
  }
}
