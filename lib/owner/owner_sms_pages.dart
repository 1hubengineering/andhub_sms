import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'owner_foundation.g.dart';
import 'owner_widgets.dart';
import 'sender_scope_picker.dart';
import 'sms_composer_panel.dart';

class OwnerNewChatPage extends StatefulWidget {
  const OwnerNewChatPage({
    this.initialBody,
    this.initialRecipient,
    this.initialSlot,
    this.title = 'New chat',
    super.key,
  });

  final String? initialBody;
  final String? initialRecipient;
  final int? initialSlot;
  final String title;

  @override
  State<OwnerNewChatPage> createState() => _OwnerNewChatPageState();
}

class _OwnerNewChatPageState extends State<OwnerNewChatPage> {
  final _entry = TextEditingController();
  final _contacts = OwnerSenderPickerApi();
  final _recipients = <String, SenderAddress>{};
  bool _group = false;
  bool _composing = false;
  bool _busy = false;
  String? _error;

  @override
  void initState() {
    super.initState();
    if (widget.initialRecipient case final recipient?) {
      _entry.text = recipient;
      if (smsMobileAddress(recipient) case final number?) {
        _recipients[number] = SenderAddress(raw: recipient, canonical: number);
        _composing = true;
      }
    }
  }

  @override
  void dispose() {
    _entry.dispose();
    super.dispose();
  }

  void _addRecipient(SenderAddress contact, String canonical) {
    _recipients.putIfAbsent(
      canonical,
      () => SenderAddress(
        raw: contact.raw,
        canonical: canonical,
        name: contact.name,
      ),
    );
  }

  Future<void> _enterNumber() async {
    if (_busy) return;
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      final number = _entry.text.trim();
      final canonical = await _contacts.normalize(number);
      if (!mounted) return;
      final mobile = canonical == null ? null : smsMobileAddress(canonical);
      if (mobile == null) {
        setState(() => _error = 'Enter an Ethiopian mobile number.');
        return;
      }
      setState(() {
        _addRecipient(SenderAddress(raw: number, canonical: mobile), mobile);
        _entry.clear();
        _composing = !_group;
      });
    } on PlatformException {
      if (mounted) setState(() => _error = 'Could not check that number.');
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _pick() async {
    if (_busy) return;
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      var list = await _contacts.pickSystemContacts();
      if (!mounted) return;
      if (list == null) {
        final granted = await _contacts.requestContactsAccess();
        if (!mounted) return;
        if (!granted) {
          setState(
            () => _error = 'Contacts access is off. Type a number instead.',
          );
          return;
        }
        list = await showOwnerContactBrowser(context, _contacts);
      }
      if (!mounted) return;
      if (list == null || list.isEmpty) return;
      final numbers = <String, SenderAddress>{
        for (final contact in list)
          ?smsMobileAddress(contact.canonical): contact,
      };
      if (numbers.isEmpty) {
        setState(() => _error = 'Choose a contact’s Ethiopian mobile number.');
        return;
      }
      if (_group) {
        setState(
          () => numbers.forEach((key, value) => _addRecipient(value, key)),
        );
        return;
      }
      final choice = numbers.length == 1
          ? numbers.keys.single
          : await showDialog<String>(
              context: context,
              builder: (dialogContext) => SimpleDialog(
                title: const Text('Choose a number'),
                children: [
                  for (final entry in numbers.entries)
                    SimpleDialogOption(
                      onPressed: () => Navigator.pop(dialogContext, entry.key),
                      child: Text(entry.value.raw),
                    ),
                ],
              ),
            );
      if (mounted && choice != null) {
        setState(() {
          _addRecipient(numbers[choice]!, choice);
          _composing = true;
        });
      }
    } on PlatformException {
      if (mounted) {
        setState(
          () => _error = 'Contacts are unavailable. You can type a number.',
        );
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final recipient = _composing && !_group ? _recipients.values.single : null;
    return Scaffold(
      appBar: AppBar(
        title: Text(
          widget.title != 'New chat'
              ? widget.title
              : recipient?.name ??
                    recipient?.raw ??
                    (_composing ? 'Group message' : widget.title),
          maxLines: 1,
          overflow: TextOverflow.ellipsis,
        ),
      ),
      body: SafeArea(
        child: !_composing
            ? OwnerList(
                children: [
                  SwitchListTile(
                    contentPadding: EdgeInsets.zero,
                    title: const Text('Group message'),
                    subtitle: _group
                        ? const Text('Each recipient gets a separate SMS.')
                        : null,
                    value: _group,
                    onChanged: _busy
                        ? null
                        : (group) => setState(() {
                            _group = group;
                            _error = null;
                            if (!group) _recipients.clear();
                          }),
                  ),
                  if (_group && _recipients.isNotEmpty)
                    Padding(
                      padding: const EdgeInsets.only(bottom: 8),
                      child: Wrap(
                        spacing: 8,
                        runSpacing: 8,
                        children: [
                          for (final entry in _recipients.entries)
                            InputChip(
                              label: Text(entry.value.name ?? entry.key),
                              deleteButtonTooltipMessage: 'Remove ${entry.key}',
                              onDeleted: _busy
                                  ? null
                                  : () => setState(
                                      () => _recipients.remove(entry.key),
                                    ),
                            ),
                        ],
                      ),
                    ),
                  TextField(
                    controller: _entry,
                    readOnly: _busy,
                    keyboardType: TextInputType.phone,
                    maxLength: 24,
                    decoration: InputDecoration(
                      labelText: 'To',
                      hintText: 'Mobile number',
                      errorText: _error,
                      border: const OutlineInputBorder(),
                      suffixIcon: IconButton(
                        tooltip: 'Choose a contact',
                        onPressed: _busy ? null : _pick,
                        icon: const Icon(Icons.contacts_outlined),
                      ),
                    ),
                    textInputAction: TextInputAction.next,
                    onChanged: (_) {
                      setState(() => _error = null);
                    },
                    onSubmitted: (_) => _enterNumber(),
                  ),
                  FilledButton(
                    onPressed: _busy || _entry.text.trim().isEmpty
                        ? null
                        : _enterNumber,
                    child: Text(_group ? 'Add recipient' : 'Continue'),
                  ),
                  if (_group)
                    FilledButton.tonal(
                      onPressed:
                          _busy ||
                              _recipients.length < 2 ||
                              _entry.text.trim().isNotEmpty
                          ? null
                          : () => setState(() => _composing = true),
                      child: const Text('Continue'),
                    ),
                ],
              )
            : OwnerContentWidth(
                child: Align(
                  alignment: Alignment.bottomCenter,
                  child: SingleChildScrollView(
                    padding: const EdgeInsets.all(12),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        if (recipient != null &&
                            (recipient.name != null ||
                                widget.title != 'New chat'))
                          Text('To ${recipient.name ?? recipient.canonical}'),
                        SmsComposerPanel(
                          compact: true,
                          showHeading: false,
                          initialBody: widget.initialBody,
                          replyAddress: recipient?.canonical,
                          replySlot: widget.initialSlot,
                          groupRecipients: _group
                              ? _recipients.keys.toList(growable: false)
                              : const [],
                          onReplySubmitted: recipient == null
                              ? null
                              : () =>
                                    Navigator.pop(context, recipient.canonical),
                        ),
                      ],
                    ),
                  ),
                ),
              ),
      ),
    );
  }
}

class OwnerSmsProfilePage extends StatefulWidget {
  const OwnerSmsProfilePage({super.key});

  @override
  State<OwnerSmsProfilePage> createState() => _OwnerSmsProfilePageState();
}

class _OwnerSmsProfilePageState extends State<OwnerSmsProfilePage> {
  final _api = OwnerSmsProfileApi();
  final _name = TextEditingController();
  OwnerSmsProfile? _profile;
  String? _message;
  bool _busy = true;
  int _revision = 0;
  late final AppLifecycleListener _lifecycle;

  @override
  void initState() {
    super.initState();
    _lifecycle = AppLifecycleListener(
      onInactive: () {
        ++_revision;
        _name.clear();
        setState(() {
          _profile = null;
          _busy = true;
          _message = null;
        });
      },
      onResume: _load,
    );
    _load();
  }

  @override
  void dispose() {
    _lifecycle.dispose();
    _name.dispose();
    super.dispose();
  }

  Future<void> _load() async {
    final revision = ++_revision;
    OwnerSmsProfile? profile;
    try {
      profile = await _api.inspect();
    } on PlatformException {
      // The owner may have lost access while this screen was opening.
    }
    if (!mounted || revision != _revision) return;
    _name.text = profile?.name ?? '';
    setState(() {
      _profile = profile;
      _busy = false;
    });
  }

  Future<void> _save(OwnerSmsProfile profile) async {
    final revision = _revision;
    setState(() {
      _busy = true;
      _message = null;
    });
    var saved = false;
    try {
      saved = await _api.save(
        OwnerSmsProfile(name: _name.text, sims: profile.sims),
      );
    } on PlatformException {
      // No profile change is assumed until Android confirms storage.
    }
    if (!mounted || revision != _revision) return;
    setState(() {
      _busy = false;
      _message = saved
          ? 'Profile saved.'
          : 'Could not save. Check your SIMs and try again.';
    });
  }

  @override
  Widget build(BuildContext context) {
    final profile = _profile;
    return Scaffold(
      appBar: AppBar(title: const Text('Profile')),
      body: SafeArea(
        child: OwnerList(
          children: [
            if (profile == null) ...[
              if (_busy)
                const LinearProgressIndicator()
              else
                TextButton(
                  onPressed: _load,
                  child: const Text('Reload profile'),
                ),
            ] else ...[
              TextField(
                controller: _name,
                enabled: !_busy,
                maxLength: 60,
                decoration: const InputDecoration(
                  labelText: 'Display name',
                  border: OutlineInputBorder(),
                ),
              ),
              const OwnerHeading('Your SIMs'),
              const SizedBox(height: 6),
              const Text('SIM labels and numbers are for your reference.'),
              const SizedBox(height: 8),
              if (profile.sims.isEmpty)
                const Text('No SIMs are available. Check Phone access.'),
              for (final sim in profile.sims)
                OwnerPanel(
                  key: ValueKey(sim.subscription),
                  children: [
                    OwnerHeading('SIM ${sim.slot}'),
                    const SizedBox(height: 8),
                    TextFormField(
                      initialValue: sim.label,
                      enabled: !_busy,
                      maxLength: 32,
                      decoration: const InputDecoration(
                        labelText: 'Label',
                        border: OutlineInputBorder(),
                      ),
                      onChanged: (value) => sim.label = value,
                    ),
                    TextFormField(
                      initialValue: sim.number,
                      enabled: !_busy,
                      maxLength: 24,
                      keyboardType: TextInputType.phone,
                      decoration: const InputDecoration(
                        labelText: 'Phone number',
                        border: OutlineInputBorder(),
                      ),
                      onChanged: (value) => sim.number = value,
                    ),
                  ],
                ),
              FilledButton(
                onPressed: _busy ? null : () => _save(profile),
                child: const Text('Save profile'),
              ),
              if (_message case final message?)
                Semantics(liveRegion: true, child: Text(message)),
            ],
          ],
        ),
      ),
    );
  }
}
