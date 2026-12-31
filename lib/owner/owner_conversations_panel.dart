import 'dart:async';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'default_sms_panel.dart';
import 'owner_foundation.g.dart';
import 'owner_message_text.dart';
import 'owner_sms_pages.dart';
import 'owner_widgets.dart';
import 'sms_composer_panel.dart';

class OwnerConversationsPanel extends StatefulWidget {
  const OwnerConversationsPanel({
    this.title = const Text('AndHub SMS'),
    required this.onOpenComposer,
    this.notificationConversation,
    super.key,
  });

  final Widget title;
  final ValueChanged<int> onOpenComposer;
  final OwnerSmsConversation? notificationConversation;

  @override
  State<OwnerConversationsPanel> createState() =>
      _OwnerConversationsPanelState();
}

class _OwnerConversationsPanelState extends State<OwnerConversationsPanel> {
  final _messaging = OwnerMessagingApi();
  final _api = OwnerConversationsApi();
  final _search = TextEditingController();
  final _searchFocus = FocusNode();
  late final AppLifecycleListener _lifecycle;
  OwnerMessagingStatus? _status;
  OwnerSmsConversation? _open;
  OwnerSmsInboxCursor? _next;
  final _searchStarts = <OwnerSmsInboxCursor?>[null];
  int _searchPage = 0;
  List<OwnerSmsConversation> _rows = [];
  bool _contactsGranted = false;
  bool _active = true;
  bool _loading = true;
  String? _notice;
  String _query = '';
  bool _searching = false;
  bool _dismissedDefaultPrompt = false;
  OwnerSmsInboxFolder? _searchFolder;
  String? _filter;
  bool _messagesUnreadOnly = false;
  int _epoch = 0;

  @override
  void initState() {
    super.initState();
    _open = widget.notificationConversation;
    _lifecycle = AppLifecycleListener(
      onInactive: _hide,
      onResume: () {
        _active = true;
        unawaited(_load());
      },
    );
    unawaited(_load());
  }

  @override
  void didUpdateWidget(covariant OwnerConversationsPanel oldWidget) {
    super.didUpdateWidget(oldWidget);
    final conversation = widget.notificationConversation;
    if (!_active ||
        conversation == null ||
        identical(conversation, oldWidget.notificationConversation)) {
      return;
    }
    ++_epoch;
    _open = conversation;
    _searchFocus.unfocus();
    _search.clear();
    _query = '';
    _searching = false;
    _searchFolder = null;
    _filter = null;
    _messagesUnreadOnly = false;
    _next = null;
    _rows = [];
    _notice = null;
    _loading = false;
    _resetPages();
  }

  @override
  void dispose() {
    _lifecycle.dispose();
    _search.dispose();
    _searchFocus.dispose();
    super.dispose();
  }

  void _hide() {
    ++_epoch;
    _search.clear();
    setState(() {
      _active = false;
      _status = null;
      _open = null;
      _next = null;
      _rows = [];
      _resetPages();
      _query = '';
      _filter = null;
      _messagesUnreadOnly = false;
      _searchFolder = null;
      _contactsGranted = false;
      _notice = null;
      _loading = false;
    });
  }

  void _resetPages() {
    _searchStarts
      ..clear()
      ..add(null);
    _searchPage = 0;
  }

  Future<void> _load({
    bool more = false,
    bool preserveRows = false,
    int step = 0,
  }) async {
    if (!_active ||
        !mounted ||
        ((more || step > 0) && (_loading || _next == null)) ||
        (step < 0 && (_loading || _searchPage == 0))) {
      return;
    }
    final epoch = ++_epoch;
    final targetPage = step == 0 ? 0 : _searchPage + step;
    final after = more || step > 0
        ? _next
        : step < 0
        ? _searchStarts[targetPage]
        : null;
    setState(() {
      _loading = true;
      _notice = null;
      if (step == 0) _resetPages();
      if (!more && !preserveRows && step == 0) {
        _rows = [];
        _next = null;
      }
    });
    OwnerMessagingStatus? status;
    OwnerSmsConversationsPage? page;
    try {
      status = await _messaging.inspect();
      if (epoch != _epoch || !mounted) return;
      if (_canRead(status) && _searchFolder == null) {
        page = await _api.conversations(_query, after);
      }
    } on PlatformException {
      // The owner APIs can be unavailable after access or focus changes.
    }
    if (!mounted || epoch != _epoch) return;
    setState(() {
      _status = status;
      _loading = false;
      if (page == null) {
        _rows = [];
        _next = null;
        _contactsGranted = false;
        if (status == null || (_canRead(status) && _searchFolder == null)) {
          _notice = 'Conversations are unavailable. Check SMS access and pull down to try again.';
        }
      } else {
        if (!more) _rows = [];
        if (step > 0) {
          // Refresh the cursor if the previous page changed between visits.
          _searchStarts.removeRange(targetPage, _searchStarts.length);
          _searchStarts.add(after);
        }
        _searchPage = targetPage;
        final seen = _rows.map((row) => row.key).toSet();
        _rows.addAll(page.rows.where((row) => seen.add(row.key)));
        _next = page.next;
        _contactsGranted = page.contactsGranted;
        if (!_contactsGranted && _filter != 'Unread') _filter = null;
      }
    });
  }

  bool _canRead(OwnerMessagingStatus? status) =>
      status?.readGranted ?? (status?.roleHeld == true);

  Future<void> _requestReadAccess() async {
    try {
      if (await _messaging.requestReadAccess()) {
        if (_active) await _load();
        return;
      }
    } on PlatformException {
      // The installation or Android may prevent requesting inbox access.
    }
    if (mounted && _active) {
      setState(() => _notice = 'Allow AndHub to read SMS in Android Settings.');
    }
  }

  Future<void> _dismissDefaultPrompt() async {
    var saved = false;
    try {
      saved = await _messaging.dismissDefaultPrompt();
    } on PlatformException {
      // Keep the prompt available if the preference cannot be saved.
    }
    if (!mounted || !_active) return;
    setState(() {
      if (saved) {
        _dismissedDefaultPrompt = true;
      } else {
        _notice = 'Could not dismiss the default SMS prompt. Try again.';
      }
    });
  }

  Future<void> _requestRole() async {
    try {
      if (await _messaging.requestRole()) {
        // The normal permission UI will also reload on resume.
        if (_active) await _load();
        return;
      }
    } on PlatformException {
      // Android may no longer offer this role request for the owner.
    }
    if (mounted && _active) {
      setState(() => _notice = 'Android’s default SMS prompt is unavailable.');
    }
  }

  Future<void> _requestContacts() async {
    try {
      await OwnerSenderPickerApi().requestContactsAccess();
    } on PlatformException {
      // Sender addresses remain usable without an available contacts provider.
    }
    if (_active) await _load();
  }

  Future<void> _reviewCallReply(String id) async {
    try {
      final revision = await _messaging.reviewCallReply(id);
      if (!mounted || !_active) return;
      if (revision != null) {
        widget.onOpenComposer(revision);
        return;
      }
    } on PlatformException {
      // The native review may have expired or the SMS role changed.
    }
    if (mounted && _active) {
      setState(() => _notice = 'This call reply is no longer available.');
    }
  }

  void _closeThread() {
    setState(() => _open = null);
    unawaited(_load());
  }

  void _closeSearch() {
    _search.clear();
    setState(() {
      _searching = false;
      _searchFolder = null;
      _query = '';
      _filter = null;
      _messagesUnreadOnly = false;
    });
    unawaited(_load());
  }

  void _openSearch() {
    setState(() => _searching = true);
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted && _searching) _searchFocus.requestFocus();
    });
  }

  void _submitSearch() {
    setState(() => _query = _search.text.trim());
    if (_searchFolder == null) unawaited(_load());
  }

  void _selectFolder(OwnerSmsInboxFolder? folder) {
    _searchFocus.unfocus();
    setState(() {
      _searchFolder = folder;
      _query = _search.text.trim();
    });
    if (folder == null) unawaited(_load());
  }

  Widget _searchField() => OwnerContentWidth(
    child: Padding(
      padding: const EdgeInsets.fromLTRB(20, 8, 20, 4),
      child: TextField(
        focusNode: _searchFocus,
        controller: _search,
        maxLength: 128,
        textInputAction: TextInputAction.search,
        onSubmitted: (_) => _submitSearch(),
        decoration: InputDecoration(
          labelText: _searchFolder == null
              ? 'Search conversations'
              : 'Search sender, recipient, or message',
          suffixIcon: IconButton(
            tooltip: 'Search SMS',
            onPressed: _submitSearch,
            icon: const Icon(Icons.search),
          ),
          border: const OutlineInputBorder(),
          counterText: '',
        ),
      ),
    ),
  );

  Widget _searchControls() {
    final textTheme = Theme.of(context).textTheme;
    final chipLabelStyle = TextStyle(fontSize: textTheme.labelMedium?.fontSize);
    final activeStyle = textTheme.labelSmall?.copyWith(
      fontWeight: FontWeight.w600,
    );
    return SingleChildScrollView(
      scrollDirection: Axis.horizontal,
      child: Row(
        spacing: 2,
        children: [
          for (final (folder, title) in const [
            (null, 'Conversations'),
            (OwnerSmsInboxFolder.inbox, 'Inbox'),
            (OwnerSmsInboxFolder.sent, 'Sent'),
          ])
            ChoiceChip(
              label: Text(title),
              labelStyle: chipLabelStyle,
              labelPadding: EdgeInsets.zero,
              padding: const EdgeInsets.symmetric(horizontal: 3, vertical: 8),
              showCheckmark: false,
              selected: _searchFolder == folder,
              onSelected: (selected) {
                if (selected) _selectFolder(folder);
              },
            ),
          PopupMenuButton<VoidCallback>(
            tooltip: 'More filters',
            icon: Badge(
              isLabelVisible:
                  _filter != null && _searchFolder == null ||
                  _messagesUnreadOnly &&
                      _searchFolder != OwnerSmsInboxFolder.sent &&
                      _searchFolder != null ||
                  _searchFolder == OwnerSmsInboxFolder.pinned ||
                  _searchFolder == OwnerSmsInboxFolder.archived,
              child: const Icon(Icons.more_horiz),
            ),
            onSelected: (apply) => apply(),
            itemBuilder: (_) => [
              for (final (folder, label) in const [
                (OwnerSmsInboxFolder.pinned, 'Pinned'),
                (OwnerSmsInboxFolder.archived, 'Archived'),
              ])
                CheckedPopupMenuItem(
                  checked: _searchFolder == folder,
                  value: () => _selectFolder(folder),
                  child: Text(label),
                ),
              if (_searchFolder == null) ...[
                const PopupMenuDivider(),
                for (final filter in [
                  'Unread',
                  if (_contactsGranted) ...[
                    'Saved contacts',
                    'Unknown senders',
                  ],
                ])
                  CheckedPopupMenuItem(
                    checked: _filter == filter,
                    value: () {
                      setState(
                        () => _filter = _filter == filter ? null : filter,
                      );
                      unawaited(_load());
                    },
                    child: Text(filter),
                  ),
              ] else if (_searchFolder != OwnerSmsInboxFolder.sent) ...[
                const PopupMenuDivider(),
                CheckedPopupMenuItem(
                  checked: _messagesUnreadOnly,
                  value: () => setState(
                    () => _messagesUnreadOnly = !_messagesUnreadOnly,
                  ),
                  child: const Text('Unread only'),
                ),
              ],
            ],
          ),
          if (_searchFolder == OwnerSmsInboxFolder.pinned)
            Text('Pinned', style: activeStyle),
          if (_searchFolder == OwnerSmsInboxFolder.archived)
            Text('Archived', style: activeStyle),
          if (_searchFolder == null && _filter != null)
            Text(_filter!, style: activeStyle),
          if (_searchFolder != null &&
              _searchFolder != OwnerSmsInboxFolder.sent &&
              _messagesUnreadOnly)
            Text('Unread only', style: activeStyle),
        ],
      ),
    );
  }

  Future<void> _newChat() async {
    await Navigator.of(
      context,
    ).push<String>(MaterialPageRoute(builder: (_) => const OwnerNewChatPage()));
    if (mounted) await _load();
  }

  bool _matchesFilter(OwnerSmsConversation row) => switch (_filter) {
    'Unread' => row.unreadCount > 0,
    'Saved contacts' => row.contactName?.isNotEmpty == true,
    'Unknown senders' => row.contactName?.isNotEmpty != true,
    _ => true,
  };

  @override
  Widget build(BuildContext context) {
    if (_open case final conversation?) {
      return PopScope(
        canPop: false,
        onPopInvokedWithResult: (didPop, _) {
          if (!didPop) _closeThread();
        },
        child: _ConversationThread(
          key: ValueKey(conversation.key),
          conversation: conversation,
          close: _closeThread,
          roleHeld: _status?.roleHeld == true,
        ),
      );
    }
    final status = _status;
    final canRead = _canRead(status);
    final roleHeld = status?.roleHeld == true;
    final filtered = _rows.where(_matchesFilter).toList(growable: false);
    final list = switch (_searchFolder) {
      final folder? when _searching && canRead => DefaultSmsPanel.search(
        searchFolder: folder,
        searchText: _query,
        searchHeader: _searchControls(),
        searchUnreadOnly: _messagesUnreadOnly,
        searchRoleHeld: roleHeld,
      ),
      _ => RefreshIndicator(
        onRefresh: () => _load(preserveRows: true),
        child: OwnerList(
          storageKey: _searching ? 'sms-search' : 'conversations',
          physics: const AlwaysScrollableScrollPhysics(),
          children: [
            if (_notice case final notice?)
              Semantics(liveRegion: true, child: Text(notice)),
            if (status != null && !canRead)
              OwnerPanel(
                children: [
                  const Text('Allow SMS access to see your conversations.'),
                  const SizedBox(height: 8),
                  FilledButton(
                    onPressed: _requestReadAccess,
                    child: const Text('Allow SMS access'),
                  ),
                ],
              ),
            if (!_searching &&
                status?.roleHeld == false &&
                status?.defaultPromptDismissed != true &&
                !_dismissedDefaultPrompt)
              OwnerPanel(
                children: [
                  Row(
                    children: [
                      const Expanded(child: Text('Default SMS app')),
                      IconButton(
                        onPressed: _dismissDefaultPrompt,
                        tooltip: 'Dismiss default SMS suggestion',
                        icon: const Icon(Icons.close),
                      ),
                    ],
                  ),
                  const Text(
                    'Make AndHub your default to receive SMS directly, change read status, and delete messages.',
                  ),
                  const SizedBox(height: 8),
                  OutlinedButton(
                    onPressed: _requestRole,
                    child: const Text('Make AndHub the default SMS app'),
                  ),
                ],
              ),
            if (canRead) ...[
              if (_searching) _searchControls(),
              if (_searching && !_loading && _notice == null)
                OwnerSmsResultSummary(
                  count: filtered.length,
                  paged: _searchPage > 0 || _next != null,
                ),
              if (!_searching)
                if (status?.callReplyId case final id?)
                  OutlinedButton.icon(
                    onPressed: () => _reviewCallReply(id),
                    icon: const Icon(Icons.reply),
                    label: const Text('Review call reply'),
                  ),
              const SizedBox(height: 12),
              if (!_loading && filtered.isEmpty && _notice == null)
                Padding(
                  padding: const EdgeInsets.symmetric(vertical: 18),
                  child: Text(
                    !_searching
                        ? 'No conversations yet.'
                        : _next == null
                        ? 'No conversations match your search.'
                        : 'No matches on this page.',
                  ),
                ),
              for (final row in filtered)
                OwnerSmsCard(
                  title: _displayName(row),
                  preview: row.outgoing ? 'You: ${row.preview}' : row.preview,
                  timestamp: row.timestamp,
                  slot: row.slot,
                  unread: row.unreadCount,
                  onTap: () => setState(() => _open = row),
                ),
              if (_searching && (_searchPage > 0 || _next != null))
                OwnerSmsPagination(
                  page: _searchPage + 1,
                  previous: _loading || _searchPage == 0
                      ? null
                      : () => _load(step: -1),
                  next: _loading || _next == null ? null : () => _load(step: 1),
                ),
              if (!_searching && _next != null)
                TextButton(
                  onPressed: _loading ? null : () => _load(more: true),
                  child: const Text('More conversations'),
                ),
            ],
            if (_loading) const LinearProgressIndicator(),
            if (!_searching && status != null) const SizedBox(height: 82),
          ],
        ),
      ),
    };
    final bar = AppBar(
      primary: false,
      automaticallyImplyLeading: false,
      leading: _searching
          ? IconButton(
              onPressed: _closeSearch,
              icon: const Icon(Icons.arrow_back),
              tooltip: 'Back to conversations',
            )
          : null,
      titleSpacing: 20,
      title: _searching ? const Text('Search messages') : widget.title,
      actions: [
        if (canRead && _searching)
          ValueListenableBuilder(
            valueListenable: _search,
            builder: (context, value, _) => IconButton(
              onPressed: value.text.isEmpty && _query.isEmpty
                  ? null
                  : () {
                      _search.clear();
                      _submitSearch();
                    },
              tooltip: 'Clear search',
              icon: const Icon(Icons.close),
            ),
          ),
        if (canRead && !_searching)
          IconButton(
            onPressed: _openSearch,
            tooltip: 'Search messages',
            icon: const Icon(Icons.search),
          ),
        if (!_searching &&
            ((canRead && !_contactsGranted) ||
                (roleHeld && status?.notifications == false)))
          PopupMenuButton<VoidCallback>(
            tooltip: 'SMS options',
            icon: const Icon(Icons.more_vert),
            onSelected: (action) => action(),
            itemBuilder: (_) => [
              if (canRead && !_contactsGranted)
                PopupMenuItem(
                  value: () => unawaited(_requestContacts()),
                  child: const Text('Show contact names'),
                ),
              if (roleHeld && status?.notifications == false)
                PopupMenuItem(
                  value: () => unawaited(_messaging.requestNotifications()),
                  child: const Text('Allow SMS notifications'),
                ),
            ],
          ),
        if (!_searching)
          IconButton(
            onPressed: () => Navigator.of(context).push<void>(
              MaterialPageRoute(builder: (_) => const OwnerSmsProfilePage()),
            ),
            tooltip: 'Profile',
            icon: const Icon(Icons.account_circle_outlined),
          ),
      ],
    );
    if (_searching) {
      return PopScope(
        canPop: false,
        onPopInvokedWithResult: (didPop, _) {
          if (!didPop) _closeSearch();
        },
        child: Column(
          children: [
            bar,
            if (canRead) _searchField(),
            Expanded(child: list),
          ],
        ),
      );
    }
    if (status == null) {
      return Column(
        children: [
          bar,
          Expanded(child: list),
        ],
      );
    }
    return Column(
      children: [
        bar,
        Expanded(
          child: Stack(
            children: [
              list,
              PositionedDirectional(
                end: 16,
                bottom: 16,
                child: FloatingActionButton.extended(
                  onPressed: _newChat,
                  icon: const Icon(Icons.add_comment_outlined),
                  label: const Text('New chat'),
                ),
              ),
            ],
          ),
        ),
      ],
    );
  }
}

String _displayName(OwnerSmsConversation conversation) =>
    switch (conversation.contactName?.trim()) {
      final name? when name.isNotEmpty => name,
      _ when conversation.address.isNotEmpty => conversation.address,
      _ => 'Unknown sender',
    };

class _ConversationThread extends StatefulWidget {
  const _ConversationThread({
    required this.conversation,
    required this.close,
    required this.roleHeld,
    super.key,
  });

  final OwnerSmsConversation conversation;
  final VoidCallback close;
  final bool roleHeld;

  @override
  State<_ConversationThread> createState() => _ConversationThreadState();
}

enum _ThreadAction { copy, pin, unpin, addLabel, removeLabel, delete }

enum _PartAction { copy, open }

class _ConversationThreadState extends State<_ConversationThread> {
  final _api = OwnerConversationsApi();
  final _messaging = OwnerMessagingApi();
  final _extras = OwnerMessageExtrasApi();
  final _scroll = ScrollController();
  final _replyFocus = FocusNode();
  List<OwnerSmsThreadMessage> _rows = [];
  OwnerSmsInboxCursor? _next;
  DialogRoute<Object?>? _dialog;
  bool _loading = false;
  bool _editing = false;
  bool _available = false;
  String? _notice;
  String? _replyContext;

  @override
  void initState() {
    super.initState();
    unawaited(_load());
  }

  @override
  void dispose() {
    _scroll.dispose();
    _replyFocus.dispose();
    final dialog = _dialog;
    if (dialog != null) {
      scheduleMicrotask(() {
        if (dialog.isActive) dialog.navigator?.removeRoute(dialog);
      });
    }
    super.dispose();
  }

  Future<void> _load({bool more = false, bool jumpToLatest = false}) async {
    if (_loading || _editing || (more && _next == null)) return;
    setState(() => _loading = true);
    OwnerSmsThreadPage? page;
    try {
      page = await _api.thread(widget.conversation.key, more ? _next : null);
    } on PlatformException {
      // Replaced by a generic message if the thread cannot be shown.
    }
    if (!mounted) return;
    setState(() {
      _loading = false;
      _available = page != null;
      if (page == null) {
        _rows = [];
        _next = null;
        _replyContext = null;
      } else {
        if (!more) _rows = [];
        final seen = _rows.map((entry) => _messageKey(entry.message)).toSet();
        _rows.addAll(
          page.rows.where((entry) => seen.add(_messageKey(entry.message))),
        );
        _next = page.next;
      }
    });
    if (jumpToLatest && _scroll.hasClients) _scroll.jumpTo(0);
  }

  String _messageKey(OwnerIncomingSms sms) =>
      '${sms.ref.rowId}:${sms.ref.receivedAt}';

  Future<void> _copyText(String text, {required String success}) async {
    var copied = false;
    try {
      copied = await _extras.copyText(text, true);
    } on PlatformException {
      // Owner clipboard access may have ended while the message was open.
    }
    if (!mounted) return;
    setState(() => _notice = copied ? success : 'Could not copy text.');
  }

  Future<void> _showPartActions(OwnerMessagePart part) async {
    if (_dialog != null || _editing || _loading) return;
    final kind = part.kind;
    final title = switch (kind) {
      OwnerMessagePartKind.phone => 'Phone number',
      OwnerMessagePartKind.link => 'Web link',
      OwnerMessagePartKind.code => 'Verification code',
      OwnerMessagePartKind.reference => 'Reference',
    };
    final copyLabel = switch (kind) {
      OwnerMessagePartKind.phone => 'Copy number',
      OwnerMessagePartKind.link => 'Copy link',
      OwnerMessagePartKind.code => 'Copy code',
      OwnerMessagePartKind.reference => 'Copy reference',
    };
    final openLabel = switch (kind) {
      OwnerMessagePartKind.phone => 'Open dialer',
      OwnerMessagePartKind.link => 'Open link',
      _ => null,
    };
    final action = await _showReview<_PartAction>(
      (context) => AlertDialog(
        title: Text(title),
        content: SingleChildScrollView(child: Text(part.value)),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context),
            child: const Text('Cancel'),
          ),
          TextButton(
            onPressed: () => Navigator.pop(context, _PartAction.copy),
            child: Text(copyLabel),
          ),
          if (openLabel != null)
            TextButton(
              onPressed: () => Navigator.pop(context, _PartAction.open),
              child: Text(openLabel),
            ),
        ],
      ),
    );
    if (!mounted) return;
    if (action == _PartAction.copy) {
      await _copyText(part.value, success: 'Copied to clipboard.');
    } else if (action == _PartAction.open && openLabel != null) {
      var opened = false;
      try {
        opened = await _extras.openTarget(
          kind == OwnerMessagePartKind.phone ? 'phone' : 'link',
          kind == OwnerMessagePartKind.phone
              ? part.value.replaceAll(RegExp(r'[^+0-9]'), '')
              : part.value,
        );
      } on PlatformException {
        // The target may be unavailable or the owner screen may be inactive.
      }
      if (!opened && mounted) {
        setState(() => _notice = 'Could not open this ${title.toLowerCase()}.');
      }
    }
  }

  Future<void> _openDraft({
    required String title,
    required String body,
    String? recipient,
    int? slot,
  }) async {
    await Navigator.of(context).push<String>(
      MaterialPageRoute(
        builder: (_) => OwnerNewChatPage(
          title: title,
          initialBody: body,
          initialRecipient: recipient,
          initialSlot: slot,
        ),
      ),
    );
    if (mounted) await _load(jumpToLatest: true);
  }

  Future<T?> _showReview<T>(WidgetBuilder builder) async {
    final route = DialogRoute<Object?>(context: context, builder: builder);
    _dialog = route;
    try {
      return await Navigator.of(context, rootNavigator: true).push(route) as T?;
    } finally {
      _dialog = null;
    }
  }

  Future<String?> _newLabel() async {
    var label = '';
    return _showReview<String>(
      (context) => AlertDialog(
        title: const Text('Add label'),
        content: TextField(
          autofocus: true,
          maxLength: 32,
          decoration: const InputDecoration(labelText: 'Label name'),
          onChanged: (value) => label = value.trim(),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context),
            child: const Text('Cancel'),
          ),
          FilledButton(
            onPressed: () {
              if (label.isNotEmpty) Navigator.pop(context, label);
            },
            child: const Text('Apply label'),
          ),
        ],
      ),
    );
  }

  Future<bool?> _delete(OwnerIncomingSms sms) async {
    final review = await _messaging.prepareDelete([sms.ref]);
    if (review == null) return false;
    var deleted = false;
    try {
      if (!mounted || review.count != 1) return false;
      final allowed = await _showReview<bool>(
        (context) => AlertDialog(
          title: const Text('Delete 1 message?'),
          content: const Text(
            'This permanently removes the selected SMS from this phone.',
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(context, false),
              child: const Text('Cancel'),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(context, true),
              child: const Text('Delete permanently'),
            ),
          ],
        ),
      );
      if (allowed != true || !mounted) return null;
      deleted = await _messaging.confirmDelete(review.id);
      return deleted;
    } finally {
      if (!deleted) {
        try {
          await _messaging.cancelDelete(review.id);
        } on PlatformException {
          // The native confirmation also expires on focus loss.
        }
      }
    }
  }

  Future<bool?> _applyAction(OwnerIncomingSms sms, _ThreadAction action) async {
    switch (action) {
      case _ThreadAction.copy:
        await _copyText(sms.body, success: 'Message copied.');
        return null;
      case _ThreadAction.delete:
        return _delete(sms);
      case _ThreadAction.pin:
      case _ThreadAction.unpin:
      case _ThreadAction.addLabel:
      case _ThreadAction.removeLabel:
        final label = switch (action) {
          _ThreadAction.addLabel => await _newLabel(),
          _ThreadAction.removeLabel => await _showReview<String>(
            (context) => SimpleDialog(
              title: const Text('Remove label'),
              children: [
                for (final label in sms.labels)
                  SimpleDialogOption(
                    onPressed: () => Navigator.pop(context, label),
                    child: Text(label),
                  ),
              ],
            ),
          ),
          _ => null,
        };
        if (!mounted ||
            (label == null &&
                (action == _ThreadAction.addLabel ||
                    action == _ThreadAction.removeLabel))) {
          return null;
        }
        final operation = switch (action) {
          _ThreadAction.pin => OwnerSmsInboxAction.pin,
          _ThreadAction.unpin => OwnerSmsInboxAction.unpin,
          _ThreadAction.addLabel => OwnerSmsInboxAction.addLabel,
          _ThreadAction.removeLabel => OwnerSmsInboxAction.removeLabel,
          _ => throw StateError('Expected a message organization action.'),
        };
        return _messaging.organize([sms.ref], operation, label);
    }
  }

  Future<void> _act(OwnerIncomingSms sms, _ThreadAction action) async {
    if (_editing || _loading) return;
    if (!widget.roleHeld && action == _ThreadAction.delete) {
      setState(
        () => _notice = 'Make AndHub your default SMS app to delete messages.',
      );
      return;
    }
    setState(() {
      _editing = true;
      _notice = null;
    });
    bool? updated;
    try {
      updated = await _applyAction(sms, action);
    } on PlatformException {
      updated = false;
    }
    if (!mounted) return;
    setState(() {
      _editing = false;
      if (updated == false) {
        _notice =
            'Could not update this message. The thread has been refreshed.';
      }
    });
    if (updated != null) await _load();
  }

  Widget _messageActions(OwnerIncomingSms sms) =>
      PopupMenuButton<_ThreadAction>(
        tooltip: 'Message actions',
        enabled: !_editing && !_loading,
        onSelected: (action) => unawaited(_act(sms, action)),
        itemBuilder: (_) => [
          PopupMenuItem(
            value: sms.pinned ? _ThreadAction.unpin : _ThreadAction.pin,
            child: Text(sms.pinned ? 'Unpin' : 'Pin'),
          ),
          const PopupMenuItem(
            value: _ThreadAction.addLabel,
            child: Text('Add label'),
          ),
          if (sms.labels.isNotEmpty)
            const PopupMenuItem(
              value: _ThreadAction.removeLabel,
              child: Text('Remove label'),
            ),
          const PopupMenuDivider(),
          const PopupMenuItem(
            value: _ThreadAction.delete,
            child: Text('Delete'),
          ),
        ],
      );

  Widget _quickActions(OwnerIncomingSms sms) {
    final enabled = !_editing && !_loading;
    final address = widget.conversation.replyAddress;
    return Wrap(
      crossAxisAlignment: WrapCrossAlignment.center,
      children: [
        IconButton(
          tooltip: 'Copy message',
          onPressed: enabled
              ? () => unawaited(_act(sms, _ThreadAction.copy))
              : null,
          icon: const Icon(Icons.content_copy_outlined, size: 20),
        ),
        IconButton(
          tooltip: 'Reply to message',
          onPressed: enabled && address != null
              ? () {
                  setState(() => _replyContext = sms.body);
                  _replyFocus.requestFocus();
                }
              : null,
          icon: const Icon(Icons.reply_outlined, size: 20),
        ),
        IconButton(
          tooltip: 'Forward message',
          onPressed: enabled
              ? () => unawaited(
                  _openDraft(
                    title: 'Forward message',
                    body: sms.body,
                    slot: sms.slot,
                  ),
                )
              : null,
          icon: const Icon(Icons.forward_outlined, size: 20),
        ),
      ],
    );
  }

  Widget _message(BuildContext context, int index) {
    final row = _rows[index];
    final sms = row.message;
    final date = DateTime.fromMillisecondsSinceEpoch(sms.receivedAt);
    final previous = index + 1 < _rows.length
        ? DateTime.fromMillisecondsSinceEpoch(
            _rows[index + 1].message.receivedAt,
          )
        : null;
    final material = MaterialLocalizations.of(context);
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    final time = material.formatTimeOfDay(
      TimeOfDay.fromDateTime(date),
      alwaysUse24HourFormat: MediaQuery.alwaysUse24HourFormatOf(context),
    );
    return Column(
      children: [
        if (!DateUtils.isSameDay(date, previous))
          Padding(
            padding: const EdgeInsets.symmetric(vertical: 10),
            child: Text(
              material.formatMediumDate(date),
              style: theme.textTheme.labelMedium,
            ),
          ),
        Semantics(
          label: row.outgoing ? 'Sent message' : 'Received message',
          child: Padding(
            padding: EdgeInsetsDirectional.only(
              start: row.outgoing ? 42 : 0,
              end: row.outgoing ? 0 : 32,
              bottom: 8,
            ),
            child: Column(
              crossAxisAlignment: row.outgoing
                  ? CrossAxisAlignment.end
                  : CrossAxisAlignment.start,
              children: [
                Row(
                  mainAxisAlignment: row.outgoing
                      ? MainAxisAlignment.end
                      : MainAxisAlignment.start,
                  children: [
                    Flexible(
                      child: DecoratedBox(
                        decoration: BoxDecoration(
                          borderRadius: BorderRadius.circular(16),
                          color: row.outgoing
                              ? scheme.primaryContainer
                              : scheme.surfaceContainerHigh,
                        ),
                        child: Padding(
                          padding: const EdgeInsets.symmetric(
                            horizontal: 14,
                            vertical: 10,
                          ),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              OwnerMessageText(
                                key: ValueKey(_messageKey(sms)),
                                body: sms.body,
                                onPartTap: (part) =>
                                    unawaited(_showPartActions(part)),
                                onCopy: (text) => unawaited(
                                  _copyText(text, success: 'Selection copied.'),
                                ),
                              ),
                              const SizedBox(height: 4),
                              Text(
                                [
                                  time,
                                  ownerSimLabel(sms.slot),
                                  if (sms.unread) 'Unread',
                                  if (sms.pinned) 'Pinned',
                                ].join(' · '),
                                style: theme.textTheme.labelSmall,
                              ),
                            ],
                          ),
                        ),
                      ),
                    ),
                    if (!row.outgoing) _messageActions(sms),
                  ],
                ),
                _quickActions(sms),
              ],
            ),
          ),
        ),
      ],
    );
  }

  @override
  Widget build(BuildContext context) {
    final replyAddress = widget.conversation.replyAddress;
    return OwnerContentWidth(
      child: LayoutBuilder(
        builder: (context, box) => Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Row(
              children: [
                IconButton(
                  onPressed: widget.close,
                  tooltip: 'Back to conversations',
                  icon: const Icon(Icons.arrow_back),
                ),
                Expanded(
                  child: Semantics(
                    header: true,
                    child: Text(
                      _available
                          ? _displayName(widget.conversation)
                          : 'Conversation',
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: Theme.of(context).textTheme.titleLarge,
                    ),
                  ),
                ),
              ],
            ),
            if (_notice case final notice?)
              Padding(
                padding: const EdgeInsets.symmetric(horizontal: 14),
                child: Semantics(liveRegion: true, child: Text(notice)),
              ),
            if (_loading) const LinearProgressIndicator(),
            Expanded(
              child: RefreshIndicator(
                onRefresh: _load,
                child: _rows.isEmpty
                    ? ListView(
                        physics: const AlwaysScrollableScrollPhysics(),
                        padding: const EdgeInsets.all(16),
                        children: [
                          if (!_loading)
                            Center(
                              child: Text(
                                _available
                                    ? 'No messages in this conversation.'
                                    : 'This conversation is unavailable.',
                              ),
                            ),
                        ],
                      )
                    : ListView.builder(
                        controller: _scroll,
                        reverse: true,
                        physics: const AlwaysScrollableScrollPhysics(),
                        padding: const EdgeInsets.symmetric(
                          horizontal: 14,
                          vertical: 8,
                        ),
                        itemCount: _rows.length + (_next == null ? 0 : 1),
                        itemBuilder: (context, index) => index == _rows.length
                            ? TextButton(
                                onPressed: _loading
                                    ? null
                                    : () => _load(more: true),
                                child: const Text('Older messages'),
                              )
                            : _message(context, index),
                      ),
              ),
            ),
            if (_available && replyAddress == null)
              const Padding(
                padding: EdgeInsets.all(16),
                child: Text('Replies are unavailable for this sender.'),
              )
            else if (_available && replyAddress != null)
              ConstrainedBox(
                constraints: BoxConstraints(maxHeight: box.maxHeight * .6),
                child: SingleChildScrollView(
                  padding: const EdgeInsets.fromLTRB(12, 0, 12, 8),
                  child: SmsComposerPanel(
                    showHeading: false,
                    compact: true,
                    replyAddress: replyAddress,
                    replySlot: widget.conversation.replySlot,
                    bodyFocusNode: _replyFocus,
                    replyContext: _replyContext,
                    onClearReplyContext: () =>
                        setState(() => _replyContext = null),
                    onReplySubmitted: () {
                      setState(() => _replyContext = null);
                      unawaited(_load(jumpToLatest: true));
                    },
                  ),
                ),
              ),
          ],
        ),
      ),
    );
  }
}
