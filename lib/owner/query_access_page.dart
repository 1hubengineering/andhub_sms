import 'dart:async';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'owner_expenses_page.dart';
import 'owner_foundation.g.dart';
import 'owner_search_export_page.dart';
import 'owner_widgets.dart';
import 'send_lab_panel.dart';
import 'sender_scope_picker.dart';

extension on QueryClient {
  String get label => switch (this) {
    QueryClient.expenses => 'Expenses',
    _ => 'App',
  };
}

class QueryAccessPage extends StatefulWidget {
  const QueryAccessPage({
    this.onTrialArmed,
    this.compact = false,
    this.showBuiltInExpenses = false,
    super.key,
  });

  final VoidCallback? onTrialArmed;
  final bool compact;
  final bool showBuiltInExpenses;

  @override
  State<QueryAccessPage> createState() => _QueryAccessPageState();
}

class _QueryAccessPageState extends State<QueryAccessPage>
    with WidgetsBindingObserver {
  final _api = OwnerQueryApi();
  final _grants = <QueryClient, QueryScope?>{};
  final _androidApps = <QueryClient, QueryAppStatus>{};
  InboxQueryStatus? _inbox;
  String? _error;
  bool _busy = false;
  bool _refreshOnIdle = false;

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
      if (_busy) {
        _refreshOnIdle = true;
      } else {
        unawaited(_run(_refresh));
      }
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  Future<void> _refresh() async {
    final inbox = await _api.inboxStatus();
    final grants = <QueryClient, QueryScope?>{};
    final apps = <QueryClient, QueryAppStatus>{};
    for (final client in _clientsFor(inbox)) {
      grants[client] = await _api.inspect(client);
      final status = await _api.appStatus(client);
      if (status != null) apps[client] = status;
    }
    _inbox = inbox;
    _grants
      ..clear()
      ..addAll(grants);
    _androidApps
      ..clear()
      ..addAll(apps);
  }

  Iterable<QueryClient> get _clients => _clientsFor(_inbox);

  Iterable<QueryClient> get _visibleClients => _clients.where(
    (client) =>
        !widget.showBuiltInExpenses ||
        client != QueryClient.expenses ||
        _grants[client] != null,
  );

  String _displayLabel(QueryClient client) =>
      widget.showBuiltInExpenses && client == QueryClient.expenses
      ? 'Expenses companion'
      : client.label;

  Iterable<QueryClient> _clientsFor(InboxQueryStatus? inbox) =>
      inbox?.androidClients?.contains(QueryClient.expenses) != false
      ? const [QueryClient.expenses]
      : const [];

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
      if (mounted) {
        setState(() => _busy = false);
        if (_refreshOnIdle) {
          _refreshOnIdle = false;
          unawaited(_run(_refresh));
        }
      }
    }
  }

  Future<void> _open(QueryClient client, {required bool connect}) async {
    if (await _api.launchApp(client, connect)) return;
    await _refresh();
    _error =
        'Could not open ${client.label}. Check that the approved app is installed.';
  }

  Future<void> _edit(QueryClient client) async {
    await showDialog<bool>(
      context: context,
      builder: (_) => QueryGrantReview(
        client: client,
        existing: _grants[client],
        inbox: _inbox,
        compact: widget.compact,
      ),
    );
    await _refresh();
  }

  Future<void> _remove(QueryClient client) async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: Text('Remove ${_displayLabel(client)} connection?'),
        content: const Text(
          'Its SMS access will end. To reconnect, approve a new request.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('Cancel'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(context, true),
            child: Text(widget.compact ? 'Remove' : 'Remove connection'),
          ),
        ],
      ),
    );
    if (confirmed != true || !mounted) return;
    await _api.revoke(client);
    _grants.remove(client);
    await _refresh();
  }

  bool _connected(QueryClient client) =>
      _grants[client] != null &&
      (_androidApps[client]?.connected ?? !widget.compact);

  Widget _card(QueryClient client) {
    final app = _androidApps[client];
    final connected = _connected(client);
    final hasGrant = _grants[client] != null;
    final canOpen = app?.canOpen == true;
    final inbox = _inbox;
    final canConnect = inbox == null || (inbox.simGranted && inbox.readGranted);
    return OwnerPanel(
      children: [
        OwnerHeading(
          widget.compact
              ? _displayLabel(client)
              : _grants[client]?.label ?? client.label,
        ),
        Text(
          connected
              ? widget.compact
                    ? 'Connected'
                    : 'Access approved'
              : hasGrant
              ? 'Connection needs review'
              : canOpen
              ? 'Ready to connect'
              : 'Install the approved ${client.label} app to connect.',
        ),
        Wrap(
          spacing: 8,
          runSpacing: 4,
          children: [
            if (!connected && canOpen)
              FilledButton(
                onPressed: _busy || !canConnect
                    ? null
                    : () => _run(() => _open(client, connect: true)),
                child: const Text('Connect'),
              ),
            if (canOpen)
              OutlinedButton(
                onPressed: _busy
                    ? null
                    : () => _run(() => _open(client, connect: false)),
                child: const Text('Open'),
              ),
            if (connected)
              TextButton(
                onPressed: _busy ? null : () => _run(() => _edit(client)),
                child: Text(
                  widget.compact
                      ? 'Edit access'
                      : 'Edit ${client.label} access',
                ),
              ),
            if (hasGrant)
              TextButton(
                onPressed: _busy ? null : () => _run(() => _remove(client)),
                child: Text(
                  widget.compact
                      ? 'Remove connection'
                      : 'Remove ${client.label} connection',
                ),
              ),
          ],
        ),
      ],
    );
  }

  Iterable<QueryClient> get _available => _visibleClients.where(
    (client) =>
        !_connected(client) &&
        (widget.compact ||
            _grants[client] != null ||
            _androidApps[client]?.canOpen == true),
  );

  @override
  Widget build(BuildContext context) => OwnerList(
    children: [
      if (widget.showBuiltInExpenses) ...[
        OwnerLink(
          icon: Icons.account_balance_wallet_outlined,
          title: 'Expenses',
          subtitle: 'Review transaction SMS on this phone',
          onTap: () => Navigator.of(context).push<void>(
            MaterialPageRoute(builder: (_) => const OwnerExpensesPage()),
          ),
        ),
        OwnerLink(
          icon: Icons.manage_search,
          title: 'Search & Export',
          subtitle: 'Filter SMS and export selected messages',
          onTap: () => Navigator.of(context).push<void>(
            MaterialPageRoute(builder: (_) => const OwnerSearchExportPage()),
          ),
        ),
      ],
      if (widget.compact && _busy && _inbox == null)
        const LinearProgressIndicator(),
      if (_inbox case final inbox?
          when !widget.compact || !inbox.readGranted || !inbox.simGranted)
        OwnerPanel(
          children: [
            OwnerHeading(
              widget.compact
                  ? 'App access'
                  : inbox.beta == true
                  ? 'Android inbox access'
                  : 'Android inbox trial',
            ),
            if (!widget.compact)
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
      else if (!widget.compact)
        const Text(
          'Preview reads use synthetic SMS. Start Android pairing from the Expenses sample.',
        ),
      if (_error case final message?) ...[
        Semantics(liveRegion: true, child: Text(message)),
        TextButton(
          onPressed: _busy ? null : () => _run(_refresh),
          child: const Text('Refresh'),
        ),
      ],
      if (!widget.compact &&
          !_busy &&
          _error == null &&
          !_visibleClients.any(_connected))
        const Text(
          'No connected apps. Start a connection from the app you want to use.',
        ),
      if (widget.compact && _visibleClients.any(_connected))
        const OwnerHeading('Connected apps'),
      for (final client in _visibleClients.where(_connected)) ...[
        _card(client),
        if (!_busy && _inbox?.beta == true) const SendLabPanel(),
      ],
      if (widget.compact && _inbox != null && _available.isNotEmpty)
        const OwnerHeading('Available apps'),
      if (!widget.compact || _inbox != null)
        for (final client in _available) _card(client),
    ],
  );
}

class QueryGrantReview extends StatefulWidget {
  const QueryGrantReview({
    required this.client,
    this.request,
    this.existing,
    this.inbox,
    this.compact = false,
    super.key,
  });
  final QueryClient client;
  final QueryReview? request;
  final QueryScope? existing;
  final InboxQueryStatus? inbox;
  final bool compact;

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
  String? _error;
  bool _busy = false;
  bool _senderEntryPending = false;

  Future<void> _save() async {
    setState(() => _busy = true);
    try {
      if (_trial) {
        _draft.from = null;
        _draft.until = null;
      }
      await OwnerQueryApi().approve(widget.client, _draft, widget.request?.id);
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

  String _period(BuildContext context, QueryScope scope) {
    if (_trial) return 'Active inbox trial';
    if (scope.from == null || scope.until == null) return 'Last 30 days (UTC)';
    final localizations = MaterialLocalizations.of(context);
    String day(int millis) => localizations.formatCompactDate(
      DateTime.fromMillisecondsSinceEpoch(millis, isUtc: true),
    );
    return '${day(scope.from!)}–${day(scope.until! - 1)} (UTC)';
  }

  Widget _advanced(QueryScope draft, QueryScope? requested) => ExpansionTile(
    title: const Text('More sharing options'),
    children: [
      _pick(draft.fields, 'PEER', 'Sender', requested: requested?.fields),
      _pick(draft.fields, 'OBSERVED_AT', 'Date', requested: requested?.fields),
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
      const ListTile(title: Text('What the app can do')),
      _pick(
        draft.operations,
        'LIST',
        'Browse history',
        requested: requested?.operations,
      ),
      _pick(
        draft.operations,
        'DETAIL',
        'Look up a message',
        requested: requested?.operations,
      ),
      _pick(
        draft.operations,
        'SEARCH',
        'Search message text',
        requested: requested?.operations,
      ),
    ],
  );

  List<Widget> _simControls(BuildContext context, QueryScope draft) => [
    Text('SIMs', style: Theme.of(context).textTheme.titleSmall),
    Wrap(
      spacing: 8,
      children: [
        for (final slot in _availableSims)
          FilterChip(
            label: Text('SIM $slot'),
            selected: draft.sims.contains(slot),
            onSelected: _busy
                ? null
                : (selected) => setState(() {
                    if (selected) {
                      draft.sims.add(slot);
                    } else {
                      draft.sims.remove(slot);
                    }
                  }),
          ),
      ],
    ),
  ];

  List<Widget> _compactControls(
    BuildContext context,
    QueryScope draft,
    QueryScope? requested,
  ) => [
    if (widget.request != null)
      Text('Choose which incoming messages ${widget.client.label} can read.'),
    ExpansionTile(
      title: const Text('Choose senders'),
      subtitle: Text(
        draft.senders.isEmpty
            ? 'No senders selected'
            : draft.senders.join(', '),
      ),
      initiallyExpanded: draft.senders.isEmpty,
      maintainState: true,
      children: [
        SenderScopePicker(
          initial: draft.senders,
          requested: requested?.allSenders == false ? requested?.senders : null,
          enabled: !_busy,
          onChanged: (senders) => setState(() => draft.senders = senders),
          onEntryPending: (pending) =>
              setState(() => _senderEntryPending = pending),
        ),
      ],
    ),
    const SizedBox(height: 8),
    ..._simControls(context, draft),
    ListTile(
      leading: const Icon(Icons.calendar_today_outlined),
      title: const Text('Message dates'),
      subtitle: Text(_period(context, draft)),
      trailing: const Icon(Icons.chevron_right),
      contentPadding: EdgeInsets.zero,
      onTap: _busy ? null : _dates,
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
    SwitchListTile(
      title: const Text('Message text'),
      subtitle: const Text('Share the available text of matching messages.'),
      contentPadding: EdgeInsets.zero,
      value: draft.fields.contains('BODY'),
      onChanged:
          _busy || (requested != null && !requested.fields.contains('BODY'))
          ? null
          : (enabled) => setState(() {
              if (enabled) {
                draft.fields.add('BODY');
              } else {
                draft.fields.remove('BODY');
              }
            }),
    ),
    _advanced(draft, requested),
    if (widget.request case final request?)
      ExpansionTile(
        title: const Text('App details'),
        children: [
          Text(request.packageName),
          Text('Signing certificate ${request.signer}'),
          if (requested != null)
            Text('Requested access\n${_describeScope(context, requested)}'),
        ],
      ),
  ];

  @override
  Widget build(BuildContext context) {
    final draft = _draft;
    final requested = _proposal;
    final readScopeIncomplete =
        (!draft.allSenders && (_senderEntryPending || draft.senders.isEmpty)) ||
        draft.directions.isEmpty ||
        draft.operations.isEmpty;
    return AlertDialog(
      title: Text('Review ${widget.client.label} access'),
      content: SingleChildScrollView(
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            if (widget.compact)
              ..._compactControls(context, draft, requested)
            else ...[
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
                  Text(
                    'Requested access\n${_describeScope(context, requested)}',
                  ),
              ],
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
              _pick(
                draft.fields,
                'PEER',
                'Sender',
                requested: requested?.fields,
              ),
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
            ],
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
          onPressed: _busy || readScopeIncomplete || draft.sims.isEmpty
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
    final period = _period(context, value);
    return '${value.allSenders ? "All senders" : display(value.senders)} · '
        '${value.sims.map((slot) => "SIM $slot").join(", ")} · ${display(value.directions)} · $period\n'
        'Fields ${display(value.fields)} · Queries ${display(value.operations)}\n'
        '${value.verification ? "Full verification-message text" : "Verification messages hidden"}';
  }
}
