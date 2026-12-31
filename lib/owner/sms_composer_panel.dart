import 'dart:async';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'owner_emoji_picker.dart';
import 'owner_foundation.g.dart';
import 'owner_widgets.dart';

final _mobileAddress = RegExp(r'^(\+251[79]|0[79])\d{8}$');

String? smsMobileAddress(String address) {
  if (!_mobileAddress.hasMatch(address)) return null;
  return address.startsWith('0') ? '+251${address.substring(1)}' : address;
}

class SmsComposerPanel extends StatefulWidget {
  const SmsComposerPanel({
    this.acceptSystemDraft = false,
    this.showHeading = true,
    this.replyAddress,
    this.replySlot,
    this.onReplySubmitted,
    this.replyContext,
    this.onClearReplyContext,
    this.bodyFocusNode,
    this.initialBody,
    this.groupRecipients = const [],
    this.historyOnly = false,
    this.compact = false,
    super.key,
  });

  final bool acceptSystemDraft;
  final bool showHeading;
  final String? replyAddress;
  final int? replySlot;
  final VoidCallback? onReplySubmitted;
  final String? replyContext;
  final VoidCallback? onClearReplyContext;
  final FocusNode? bodyFocusNode;
  final String? initialBody;
  final List<String> groupRecipients;
  final bool historyOnly;
  final bool compact;

  @override
  State<SmsComposerPanel> createState() => _SmsComposerPanelState();
}

enum _SmsDelivery {
  ready('Ready'),
  sending('Waiting for Android'),
  submitted('Submitted to carrier'),
  sentWithoutHistory('Submitted to carrier · Sent history unavailable'),
  blocked('Not sent'),
  unknown('Send outcome unknown');

  const _SmsDelivery(this.label);

  final String label;

  bool get canSend => this == ready || this == blocked;
}

class _GroupRecipient {
  _GroupRecipient(this.address);

  final String address;
  String? actionId;
  _SmsDelivery delivery = _SmsDelivery.ready;
}

class _SmsComposerPanelState extends State<SmsComposerPanel> {
  final _api = OwnerSmsComposerApi();
  final _recipient = TextEditingController();
  final _body = TextEditingController();
  late final AppLifecycleListener _lifecycle;
  SmsComposerSnapshot? _snapshot;
  Timer? _refreshTimer;
  String? _message;
  int? _slot;
  bool _busy = false;
  bool _refreshOnIdle = false;
  bool _callReply = false;
  bool _systemHandoff = false;
  String? _replyDraftId;
  String? _confirmedReplyId;
  late final List<_GroupRecipient> _group;
  bool _groupStarted = false;
  bool _groupSending = false;
  bool _interrupted = false;

  bool get _threadReply => widget.replyAddress != null;
  bool get _groupMessage => widget.groupRecipients.isNotEmpty;
  bool get _groupLocked =>
      _group.any((recipient) => !recipient.delivery.canSend);

  @override
  void initState() {
    super.initState();
    _slot = widget.replySlot;
    _body.text = widget.initialBody ?? '';
    _group = [
      for (final address in {
        for (final raw in widget.groupRecipients) ?smsMobileAddress(raw),
      })
        _GroupRecipient(address),
    ];
    if (widget.replyAddress case final address?) {
      _recipient.text = address;
    }
    _lifecycle = AppLifecycleListener(
      onResume: () {
        if (_busy) {
          _refreshOnIdle = true;
        } else {
          unawaited(_refresh());
        }
      },
      onInactive: () {
        if (_groupSending) _interrupted = true;
      },
      onHide: () {
        if (_groupSending) _interrupted = true;
      },
      onPause: () => _refreshTimer?.cancel(),
    );
    unawaited(_refresh());
  }

  @override
  void dispose() {
    _lifecycle.dispose();
    _refreshTimer?.cancel();
    _recipient.dispose();
    _body.dispose();
    super.dispose();
  }

  Future<void> _refresh([
    Future<String?> Function()? change,
    bool preparedReply = false,
  ]) async {
    if (_busy) return;
    _refreshTimer?.cancel();
    setState(() => _busy = true);
    try {
      final message = await change?.call();
      final snapshot = await _api.inspect();
      SystemSmsDraft? systemDraft;
      if (!_threadReply &&
          widget.acceptSystemDraft &&
          snapshot != null &&
          snapshot.pending == null) {
        try {
          systemDraft = await OwnerMessagingApi().takeDraft();
        } on PlatformException {
          // The default messaging profile is optional.
        }
      }
      if (!mounted) return;
      final replyAction = snapshot?.actions
          .where((action) => action.draftId == _confirmedReplyId)
          .firstOrNull;
      final completedReply = replyAction?.state == 'submitted';
      setState(() {
        if (change != null) {
          _message = message;
        } else if (snapshot?.permitted == true &&
            _snapshot?.permitted == false) {
          _message = null;
        }
        _snapshot = snapshot;
        if (snapshot != null) _updateGroupDelivery(snapshot);
        if (_threadReply &&
            preparedReply &&
            message == null &&
            snapshot?.pending?.recipient == widget.replyAddress) {
          _replyDraftId = snapshot?.pending?.id;
        }
        if (completedReply) {
          _confirmedReplyId = null;
          _body.clear();
        } else if (_confirmedReplyId != null && snapshot != null) {
          switch (replyAction?.state) {
            case 'dispatching':
              break;
            case 'failed':
              _confirmedReplyId = null;
              _message = 'Send blocked.';
            default:
              _confirmedReplyId = null;
              _body.clear();
              _message = 'Send outcome unknown.';
          }
        }
        if (systemDraft case final draft?) {
          if (draft.multimedia) {
            _message = 'Use your usual messaging app to send MMS.';
          } else {
            _callReply = draft.callReply;
            _systemHandoff = true;
            _slot = null;
            _recipient.text = draft.recipient;
            _body.text = draft.body;
          }
        }
        if (!_groupLocked &&
            snapshot != null &&
            !snapshot.activeSlots.contains(_slot)) {
          _slot = _systemHandoff ? null : snapshot.suggestedSlot;
        }
      });
      if (completedReply) {
        widget.onClearReplyContext?.call();
        widget.onReplySubmitted?.call();
      }
      if (snapshot?.actions.any((action) => action.state == 'dispatching') ??
          false) {
        _refreshTimer = Timer(const Duration(seconds: 2), () => _refresh());
      }
    } on PlatformException {
      if (mounted) {
        setState(
          () => _message = 'SMS status is unavailable. Refresh to check.',
        );
      }
    } finally {
      if (mounted) {
        setState(() => _busy = false);
        if (_refreshOnIdle) {
          _refreshOnIdle = false;
          unawaited(_refresh());
        }
      }
    }
  }

  Future<String?> _prepare(int slot) {
    FocusScope.of(context).unfocus();
    return _api.prepare(
      widget.replyAddress ?? _recipient.text,
      _body.text,
      slot,
      _systemHandoff || _threadReply,
    );
  }

  Future<String?> _requestAccess() async => await _api.requestAccess()
      ? null
      : 'Sending needs SMS and Phone access. Check AndHub permissions in Android Settings if a prompt does not appear.';

  Future<String?> _sendNow(int slot) async {
    final address = widget.replyAddress;
    if (address == null) return 'Choose a recipient.';
    OwnerSmsSubmission submission;
    try {
      submission = await _api.sendNow(address, _body.text, slot);
    } on PlatformException {
      if (mounted) _body.clear();
      return 'Send outcome unknown.';
    }
    if (!mounted) return null;
    if (submission.id == null) {
      if (submission.error == null) _body.clear();
      return submission.error ?? 'Send outcome unknown.';
    }
    _confirmedReplyId = submission.id;
    FocusScope.of(context).unfocus();
    return null;
  }

  Future<void> _insertEmoji() async {
    final emoji = await showOwnerEmojiPicker(context);
    if (!mounted || emoji == null || _bodyLocked) return;
    final text = _body.text;
    final selection = _body.selection;
    final start = selection.isValid
        ? selection.start.clamp(0, text.length)
        : text.length;
    final end = selection.isValid
        ? selection.end.clamp(0, text.length)
        : text.length;
    setState(() {
      _body.value = TextEditingValue(
        text: text.replaceRange(start, end, emoji),
        selection: TextSelection.collapsed(offset: start + emoji.length),
      );
    });
  }

  bool get _bodyLocked => _busy || _groupLocked || _confirmedReplyId != null;

  Widget _emojiButton() => IconButton(
    tooltip: 'Insert emoji',
    icon: const Icon(Icons.emoji_emotions_outlined),
    onPressed: _bodyLocked ? null : _insertEmoji,
  );

  void _updateGroupDelivery(SmsComposerSnapshot snapshot) {
    for (final recipient in _group) {
      if (recipient.delivery != _SmsDelivery.sending) continue;
      final action = snapshot.actions
          .where((action) => action.draftId == recipient.actionId)
          .firstOrNull;
      recipient.delivery = switch (action?.state) {
        'dispatching' => _SmsDelivery.sending,
        'submitted' when action?.sentHistorySaved == false =>
          _SmsDelivery.sentWithoutHistory,
        'submitted' => _SmsDelivery.submitted,
        'failed' => _SmsDelivery.blocked,
        _ => _SmsDelivery.unknown,
      };
    }
  }

  Future<String?> _sendGroup(int slot) async {
    if (_group.length < 2) return 'Choose at least two recipients.';
    final body = _body.text;
    final eligible = _group
        .where((recipient) => recipient.delivery.canSend)
        .toList();
    FocusScope.of(context).unfocus();
    setState(() {
      _groupStarted = true;
      _groupSending = true;
      _interrupted = false;
    });
    String? error;
    try {
      for (final recipient in eligible) {
        if (!mounted || _interrupted) break;
        setState(() => recipient.delivery = _SmsDelivery.sending);
        OwnerSmsSubmission? response;
        try {
          response = await _api.sendNow(recipient.address, body, slot);
        } on PlatformException {
          // The platform may have accepted the SMS before the response was lost.
        }
        if (!mounted) return null;
        setState(() {
          recipient.actionId = response?.id;
          if (recipient.actionId == null) {
            recipient.delivery = response?.error != null
                ? _SmsDelivery.blocked
                : _SmsDelivery.unknown;
          }
        });
        error ??= response?.id == null ? response?.error : null;
        if (recipient.actionId != null && !_interrupted) {
          // Record available evidence before another send can displace it.
          try {
            final snapshot = await _api.inspect();
            if (mounted && snapshot != null) {
              setState(() => _updateGroupDelivery(snapshot));
            }
          } on PlatformException {
            // A later refresh can still find the action by its native ID.
          }
        }
      }
      return _interrupted
          ? 'Sending paused. Check each recipient’s status.'
          : error;
    } finally {
      if (mounted) setState(() => _groupSending = false);
    }
  }

  Widget _compactComposer(SmsComposerSnapshot snapshot) {
    final slot = _slot;
    final hasActiveSlot = snapshot.activeSlots.contains(slot);
    final canSubmitGroup =
        !_groupMessage ||
        (_group.length >= 2 &&
            _group.any((recipient) => recipient.delivery.canSend));
    final VoidCallback? send =
        _busy ||
            slot == null ||
            !hasActiveSlot ||
            !canSubmitGroup ||
            _body.text.trim().isEmpty ||
            _confirmedReplyId != null
        ? null
        : () =>
              _refresh(() => _groupMessage ? _sendGroup(slot) : _sendNow(slot));
    return PopScope(
      canPop: !_groupSending,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          if (_groupMessage) ...[
            const Text('Each recipient gets a separate SMS.'),
            for (final recipient in _group)
              Semantics(
                liveRegion: _groupStarted,
                child: Text(
                  _groupStarted
                      ? '${recipient.address} · ${recipient.delivery.label}'
                      : recipient.address,
                ),
              ),
          ],
          if (widget.replyContext case final reply?)
            Row(
              children: [
                const Icon(Icons.reply_rounded),
                const SizedBox(width: 8),
                Expanded(
                  child: Text(
                    reply,
                    maxLines: 2,
                    overflow: TextOverflow.ellipsis,
                  ),
                ),
                IconButton(
                  tooltip: 'Clear reply context',
                  onPressed: widget.onClearReplyContext,
                  icon: const Icon(Icons.close_rounded),
                ),
              ],
            ),
          if (_message case final message?)
            Semantics(liveRegion: true, child: Text(message)),
          if (!snapshot.permitted)
            TextButton(
              onPressed: _busy ? null : () => _refresh(_requestAccess),
              child: const Text('Allow SMS and Phone access'),
            )
          else ...[
            if (!hasActiveSlot)
              Text(
                _groupLocked
                    ? 'The original sending SIM is unavailable.'
                    : 'Choose an active SIM to send.',
              ),
            Align(
              alignment: AlignmentDirectional.centerEnd,
              child: PopupMenuButton<int>(
                tooltip: 'Choose SIM',
                enabled:
                    !_busy && !_groupLocked && snapshot.activeSlots.isNotEmpty,
                initialValue: slot,
                onSelected: (slot) => setState(() => _slot = slot),
                itemBuilder: (_) => [
                  for (final active in snapshot.activeSlots)
                    PopupMenuItem(value: active, child: Text('SIM $active')),
                ],
                child: ConstrainedBox(
                  constraints: const BoxConstraints(
                    minHeight: 48,
                    minWidth: 48,
                  ),
                  child: Padding(
                    padding: const EdgeInsets.symmetric(horizontal: 10),
                    child: Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        Flexible(
                          child: Text(
                            slot == null ? 'Choose SIM' : 'SIM $slot',
                          ),
                        ),
                        const Icon(Icons.arrow_drop_down),
                      ],
                    ),
                  ),
                ),
              ),
            ),
            Row(
              crossAxisAlignment: CrossAxisAlignment.end,
              children: [
                Expanded(
                  child: TextField(
                    focusNode: widget.bodyFocusNode,
                    controller: _body,
                    readOnly: _bodyLocked,
                    decoration: InputDecoration(
                      hintText: 'SMS message',
                      suffixIcon: _emojiButton(),
                      filled: true,
                      border: const OutlineInputBorder(
                        borderRadius: BorderRadius.all(Radius.circular(20)),
                      ),
                    ),
                    keyboardType: TextInputType.multiline,
                    maxLines: 3,
                    minLines: 1,
                    onChanged: (_) => setState(() {}),
                  ),
                ),
                if (!_groupMessage) ...[
                  const SizedBox(width: 8),
                  IconButton.filled(
                    tooltip: 'Send SMS',
                    icon: const Icon(Icons.send_rounded),
                    onPressed: send,
                  ),
                ],
              ],
            ),
            if (_groupMessage && canSubmitGroup)
              Padding(
                padding: const EdgeInsets.only(top: 8),
                child: Align(
                  alignment: AlignmentDirectional.centerEnd,
                  child: FilledButton.icon(
                    onPressed: send,
                    icon: const Icon(Icons.send_rounded),
                    label: Text(
                      _groupStarted
                          ? 'Send to remaining recipients'
                          : 'Send separate SMS messages',
                    ),
                  ),
                ),
              ),
            if (_confirmedReplyId case final id?)
              for (final action in snapshot.actions.where(
                (action) => action.draftId == id,
              ))
                Semantics(
                  liveRegion: true,
                  child: Text(switch (action.state) {
                    'dispatching' => 'Sending…',
                    'failed' => 'Send blocked',
                    'outcome_unknown' => 'Send outcome unknown',
                    _ => 'Submitted to carrier',
                  }),
                ),
          ],
        ],
      ),
    );
  }

  Future<String?> _confirm(SendLabDraft draft) async {
    final claimed = await _api.confirm(draft.id);
    if (!claimed) {
      return 'Send was blocked. Check permissions and the selected SIM.';
    }
    if (mounted) {
      if (_threadReply) {
        _confirmedReplyId = draft.id;
        _replyDraftId = null;
      } else {
        _recipient.clear();
      }
      _body.clear();
      _callReply = false;
      _systemHandoff = false;
    }
    return null;
  }

  Future<String?> _edit(SendLabDraft draft) async {
    if (!await _api.cancel(draft.id)) return 'Refresh to check this draft.';
    if (mounted) {
      _replyDraftId = null;
      _recipient.text = widget.replyAddress ?? draft.recipient;
      _body.text = draft.body;
    }
    return null;
  }

  Widget _sendStatus(CarrierLabAction action) {
    final status = switch (action.state) {
      'submitted' =>
        action.sentHistorySaved == false
            ? 'Submitted to carrier · Sent history unavailable'
            : 'Submitted to carrier',
      'dispatching' => 'Waiting for Android',
      'failed' => 'Send blocked',
      _ => 'Send outcome unknown',
    };
    return Semantics(liveRegion: true, child: Text('${action.sim} · $status'));
  }

  @override
  Widget build(BuildContext context) {
    final snapshot = _snapshot;
    if (snapshot == null) return const SizedBox.shrink();
    if (widget.historyOnly) {
      if (snapshot.actions.isEmpty) return const SizedBox.shrink();
      return OwnerPanel(
        children: [
          const OwnerHeading('Recent SMS sends'),
          for (final action in snapshot.actions) _sendStatus(action),
        ],
      );
    }
    if (widget.compact) return _compactComposer(snapshot);
    final draft = snapshot.pending;
    final slot = _slot;
    final unrelatedDraft =
        _threadReply &&
        draft != null &&
        (draft.id != _replyDraftId || draft.recipient != widget.replyAddress);
    return OwnerPanel(
      children: [
        if (widget.showHeading)
          OwnerHeading(_callReply ? 'Call reply' : 'Compose SMS'),
        if (_message case final message?)
          Semantics(liveRegion: true, child: Text(message)),
        if (!snapshot.permitted) ...[
          const Text(
            'SMS access sends messages. Phone access shows the available SIMs.',
          ),
          OutlinedButton(
            onPressed: _busy ? null : () => _refresh(_requestAccess),
            child: const Text('Allow SMS and Phone access'),
          ),
        ] else if (unrelatedDraft) ...[
          const Text('Finish the pending SMS draft before replying here.'),
        ] else if (draft != null) ...[
          const Text('Review SMS'),
          Semantics(
            container: true,
            label: 'Recipient ${draft.recipient}',
            excludeSemantics: true,
            child: Text('Recipient ${draft.recipient}'),
          ),
          Text('Sending from ${draft.sim}'),
          Text(draft.body),
          const Text('Carrier SMS charges may apply.'),
          Wrap(
            spacing: 8,
            children: [
              FilledButton(
                onPressed: _busy ? null : () => _refresh(() => _confirm(draft)),
                child: Text('Send from ${draft.sim}'),
              ),
              OutlinedButton(
                onPressed: _busy ? null : () => _refresh(() => _edit(draft)),
                child: const Text('Edit draft'),
              ),
            ],
          ),
        ] else ...[
          TextField(
            controller: _recipient,
            decoration: const InputDecoration(labelText: 'Mobile number'),
            keyboardType: TextInputType.phone,
            maxLength: 24,
            readOnly: _threadReply,
            autocorrect: false,
            enableSuggestions: false,
          ),
          if (snapshot.activeSlots.isEmpty)
            const Text('No active SIM is available.'),
          if (_systemHandoff && slot == null && snapshot.activeSlots.isNotEmpty)
            Text(
              _callReply
                  ? 'Choose a SIM for this reply.'
                  : 'Choose a SIM for this message.',
            ),
          Wrap(
            spacing: 8,
            children: [
              for (final active in snapshot.activeSlots)
                ChoiceChip(
                  label: Text('SIM $active'),
                  selected: active == slot,
                  onSelected: _busy
                      ? null
                      : (_) => setState(() => _slot = active),
                ),
            ],
          ),
          TextField(
            controller: _body,
            decoration: InputDecoration(
              labelText: 'SMS message',
              suffixIcon: _emojiButton(),
            ),
            keyboardType: TextInputType.multiline,
            maxLines: 4,
            minLines: 2,
          ),
          FilledButton.icon(
            onPressed: _busy || slot == null
                ? null
                : () => _refresh(() => _prepare(slot), _threadReply),
            icon: const Icon(Icons.arrow_forward),
            label: const Text('Review SMS'),
          ),
        ],
        for (final action in snapshot.actions) _sendStatus(action),
        OutlinedButton(
          onPressed: _busy ? null : () => _refresh(),
          child: const Text('Refresh SMS status'),
        ),
      ],
    );
  }
}
