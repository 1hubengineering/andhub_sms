import 'dart:async';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'owner_foundation.g.dart';

const _maxSenders = 10;
const _contactsUnavailable =
    'Contacts are unavailable. You can still enter a sender manually.';

class SenderScopePicker extends StatefulWidget {
  const SenderScopePicker({
    required this.initial,
    required this.onChanged,
    required this.onEntryPending,
    this.requested,
    this.enabled = true,
    this.fieldLabel = 'Allowed SMS senders',
    super.key,
  });

  final List<String> initial;
  final List<String>? requested;
  final bool enabled;
  final String fieldLabel;
  final ValueChanged<List<String>> onChanged;
  final ValueChanged<bool> onEntryPending;

  @override
  State<SenderScopePicker> createState() => _SenderScopePickerState();
}

class _SenderScopePickerState extends State<SenderScopePicker> {
  final _api = OwnerSenderPickerApi();
  final _manual = TextEditingController();
  final _selected = <String, List<SenderAddress>>{};
  Set<String>? _requested;
  bool _busy = true;
  String? _message;

  @override
  void initState() {
    super.initState();
    if (widget.requested != null) _requested = {};
    unawaited(_prepare());
  }

  @override
  void dispose() {
    _manual.dispose();
    super.dispose();
  }

  Future<void> _prepare() async {
    try {
      for (final address in widget.requested ?? const <String>[]) {
        final canonical = await _api.normalize(address);
        if (canonical != null) _requested!.add(canonical);
      }
      for (final raw in widget.initial) {
        final canonical = await _api.normalize(raw);
        if (canonical != null) {
          _remember(SenderAddress(raw: raw, canonical: canonical));
        }
      }
      if (mounted && widget.initial.isNotEmpty) _publish();
    } on PlatformException {
      _message =
          'Could not load sender selection. Close the review and try again.';
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  bool _remember(SenderAddress entry) {
    final choices = _selected.putIfAbsent(entry.canonical, () => []);
    final duplicate = choices.isNotEmpty;
    if (entry.name != null) choices.removeWhere((item) => item.name == null);
    if (choices.isEmpty ||
        (entry.name != null &&
            !choices.any((item) => _sameSelection(item, entry)))) {
      choices.add(entry);
    }
    return duplicate;
  }

  void _publish() => widget.onChanged(_selected.keys.toList());

  void _add(Iterable<SenderAddress> entries) {
    var duplicates = false;
    var outsideRequest = false;
    var atLimit = false;
    for (final entry in entries) {
      if (_requested?.contains(entry.canonical) == false) {
        outsideRequest = true;
        continue;
      }
      if (!_selected.containsKey(entry.canonical) &&
          _selected.length >= _maxSenders) {
        atLimit = true;
        continue;
      }
      duplicates = _remember(entry) || duplicates;
    }
    _publish();
    _message = [
      if (outsideRequest) 'Some addresses are outside the app’s request.',
      if (atLimit) 'Choose up to $_maxSenders different senders.',
      if (duplicates) 'Equivalent addresses count as one sender.',
    ].join(' ');
  }

  Future<void> _addManual() async {
    final input = _manual.text.trim();
    if (_busy || input.isEmpty) return;
    setState(() => _busy = true);
    try {
      final canonical = await _api.normalize(input);
      if (!mounted) return;
      if (canonical == null) {
        _message =
            'Enter a valid phone number, numeric short code, or sender ID.';
        return;
      }
      if (_requested?.contains(canonical) == false) {
        _message = 'This address is outside the app’s request.';
        return;
      }
      if (!_selected.containsKey(canonical) &&
          _selected.length >= _maxSenders) {
        _message = 'Choose up to $_maxSenders different senders.';
        return;
      }
      _add([SenderAddress(raw: input, canonical: canonical)]);
      _manual.clear();
      widget.onEntryPending(false);
    } on PlatformException {
      _message = 'Could not check this sender. Try again.';
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _browse() async {
    setState(() {
      _busy = true;
      _message = null;
    });
    try {
      var addresses = await _api.pickSystemContacts();
      if (!mounted) return;
      if (addresses == null) {
        final granted = await _api.requestContactsAccess();
        if (!mounted) return;
        if (!granted) {
          _message =
              'Contacts access is off. You can still enter a sender manually.';
          return;
        }
        addresses = await showOwnerContactBrowser(
          context,
          _api,
          requested: _requested,
          approved: _selected.keys.toSet(),
        );
      }
      if (mounted && addresses != null && addresses.isNotEmpty) _add(addresses);
    } on PlatformException catch (error) {
      _message = error.message ?? _contactsUnavailable;
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final enabled = widget.enabled && !_busy;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        OutlinedButton.icon(
          onPressed: enabled ? _browse : null,
          icon: const Icon(Icons.contacts_outlined),
          label: const Text('Browse contacts'),
        ),
        TextField(
          controller: _manual,
          enabled: enabled,
          autocorrect: false,
          enableSuggestions: false,
          textCapitalization: TextCapitalization.none,
          inputFormatters: [LengthLimitingTextInputFormatter(64)],
          onChanged: (value) {
            widget.onEntryPending(value.trim().isNotEmpty);
            setState(() => _message = null);
          },
          onSubmitted: (_) => _addManual(),
          decoration: InputDecoration(
            labelText: widget.fieldLabel,
            helperText: 'Phone number, short code, or sender ID',
          ),
        ),
        TextButton(
          onPressed: enabled ? _addManual : null,
          child: const Text('Add sender'),
        ),
        if (_message case final message? when message.isNotEmpty)
          Semantics(liveRegion: true, child: Text(message)),
        if (_selected.isNotEmpty) ...[
          Text(
            'Selected SMS senders',
            style: Theme.of(context).textTheme.titleSmall,
          ),
          for (final entry in _selected.entries)
            ListTile(
              dense: true,
              contentPadding: EdgeInsets.zero,
              title: Text(entry.key),
              subtitle: _selectionDetails(entry.value),
              trailing: IconButton(
                tooltip: 'Remove ${entry.key}',
                icon: const Icon(Icons.close),
                onPressed: enabled
                    ? () => setState(() {
                        _selected.remove(entry.key);
                        _message = null;
                        _publish();
                      })
                    : null,
              ),
            ),
        ],
      ],
    );
  }

  Widget? _selectionDetails(List<SenderAddress> entries) {
    final labels = entries
        .where((item) => item.name != null || item.raw != item.canonical)
        .map(
          (item) => [
            if (item.name != null) item.name!,
            if (item.label != null) item.label!,
            item.raw,
          ].join(' · '),
        );
    return labels.isEmpty ? null : Text(labels.join('\n'));
  }
}

bool _sameSelection(SenderAddress first, SenderAddress second) =>
    first.canonical == second.canonical &&
    first.raw == second.raw &&
    first.name == second.name &&
    first.label == second.label;

Future<List<SenderAddress>?> showOwnerContactBrowser(
  BuildContext context,
  OwnerSenderPickerApi api, {
  Set<String>? requested,
  Set<String> approved = const {},
}) {
  return showDialog<List<SenderAddress>>(
    context: context,
    builder: (_) =>
        _ContactBrowser(api: api, requested: requested, approved: approved),
  );
}

class _ContactBrowser extends StatefulWidget {
  const _ContactBrowser({
    required this.api,
    required this.requested,
    required this.approved,
  });

  final OwnerSenderPickerApi api;
  final Set<String>? requested;
  final Set<String> approved;

  @override
  State<_ContactBrowser> createState() => _ContactBrowserState();
}

class _ContactBrowserState extends State<_ContactBrowser>
    with WidgetsBindingObserver {
  final _search = TextEditingController();
  final _selected = <SenderAddress>[];
  SenderContact? _contact;
  late Future<SenderContactPage> _contacts;
  Future<List<SenderAddress>>? _addresses;
  Timer? _debounce;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _contacts = widget.api.contacts('');
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _debounce?.cancel();
    _search.dispose();
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state != AppLifecycleState.resumed) return;
    setState(() {
      if (_contact case final contact?) {
        _addresses = widget.api.contactAddresses(contact);
      } else {
        _contacts = widget.api.contacts(_search.text);
      }
    });
  }

  void _searchByName(String value) {
    _debounce?.cancel();
    _debounce = Timer(const Duration(milliseconds: 200), () {
      setState(() {
        _contacts = widget.api.contacts(value);
      });
    });
  }

  @override
  Widget build(BuildContext context) {
    final contact = _contact;
    final selected = _selected.map((entry) => entry.canonical).toSet();
    final room = {...widget.approved, ...selected}.length < _maxSenders;
    return Dialog(
      child: SizedBox(
        width: 460,
        height: 560,
        child: Padding(
          padding: const EdgeInsets.all(16),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              if (contact != null)
                Align(
                  alignment: AlignmentDirectional.centerStart,
                  child: TextButton.icon(
                    onPressed: () => setState(() {
                      _contact = null;
                      _addresses = null;
                      _contacts = widget.api.contacts(_search.text);
                    }),
                    icon: const Icon(Icons.arrow_back),
                    label: const Text('Back to contacts'),
                  ),
                ),
              Text(
                contact?.name ?? 'Browse contacts',
                style: Theme.of(context).textTheme.titleLarge,
              ),
              if (contact == null)
                TextField(
                  controller: _search,
                  onChanged: _searchByName,
                  inputFormatters: [LengthLimitingTextInputFormatter(100)],
                  decoration: const InputDecoration(
                    labelText: 'Search contacts by name',
                    prefixIcon: Icon(Icons.search),
                  ),
                ),
              const SizedBox(height: 8),
              Expanded(
                child: contact == null
                    ? FutureBuilder(future: _contacts, builder: _contactResults)
                    : FutureBuilder(
                        future: _addresses,
                        builder: (context, snapshot) => _result(
                          snapshot,
                          (entries) => entries.isEmpty
                              ? const Text(
                                  'No supported SMS addresses for this contact.',
                                )
                              : ListView(
                                  children: [
                                    for (final entry in entries)
                                      _number(
                                        entry,
                                        room ||
                                            selected.contains(
                                              entry.canonical,
                                            ) ||
                                            widget.approved.contains(
                                              entry.canonical,
                                            ),
                                      ),
                                  ],
                                ),
                        ),
                      ),
              ),
              if (!room)
                const Text('Up to $_maxSenders different senders per grant.'),
              OverflowBar(
                alignment: MainAxisAlignment.end,
                children: [
                  TextButton(
                    onPressed: () => Navigator.pop(context),
                    child: const Text('Cancel'),
                  ),
                  FilledButton(
                    onPressed: _selected.isEmpty
                        ? null
                        : () => Navigator.pop(context, _selected),
                    child: Text('Use selected (${selected.length})'),
                  ),
                ],
              ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _contactResults(
    BuildContext context,
    AsyncSnapshot<SenderContactPage> snapshot,
  ) => _result(
    snapshot,
    (page) => page.contacts.isEmpty
        ? const Text('No matching contacts with phone numbers.')
        : ListView.builder(
            itemCount: page.contacts.length + (page.hasMore ? 1 : 0),
            itemBuilder: (context, index) {
              if (index == page.contacts.length) {
                return const ListTile(
                  title: Text('Enter more of the name to find other contacts.'),
                );
              }
              final contact = page.contacts[index];
              return ListTile(
                title: Text(contact.name),
                trailing: const Icon(Icons.chevron_right),
                onTap: () => setState(() {
                  _debounce?.cancel();
                  _contact = contact;
                  _addresses = widget.api.contactAddresses(contact);
                }),
              );
            },
          ),
  );

  Widget _number(SenderAddress entry, bool room) {
    final selected = _selected.any((item) => _sameSelection(item, entry));
    final allowed = widget.requested?.contains(entry.canonical) ?? true;
    return CheckboxListTile(
      contentPadding: EdgeInsets.zero,
      title: Text(entry.raw),
      subtitle: Text(
        allowed ? entry.label ?? 'Phone' : 'Outside the app’s request',
      ),
      value: selected,
      onChanged: !allowed || (!selected && !room)
          ? null
          : (checked) => setState(() {
              if (checked == true) {
                _selected.add(entry);
              } else {
                _selected.removeWhere((item) => _sameSelection(item, entry));
              }
            }),
    );
  }

  Widget _result<T>(AsyncSnapshot<T> snapshot, Widget Function(T) render) {
    if (snapshot.connectionState != ConnectionState.done) {
      return const Center(child: CircularProgressIndicator());
    }
    if (snapshot.hasError) {
      final error = snapshot.error;
      return Text(
        error is PlatformException
            ? error.message ?? _contactsUnavailable
            : _contactsUnavailable,
      );
    }
    return render(snapshot.requireData);
  }
}
