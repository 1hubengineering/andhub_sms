import 'dart:async';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'owner_foundation.g.dart';
import 'owner_widgets.dart';

enum _SmsDateRange {
  all('All dates'),
  week('Last 7 days', days: 7),
  thirtyDays('Last 30 days', days: 30),
  threeMonths('Last 3 months', months: 3),
  sixMonths('Last 6 months', months: 6),
  twelveMonths('Last 12 months', months: 12);

  const _SmsDateRange(this.label, {this.days = 0, this.months = 0});

  final String label;
  final int days;
  final int months;

  int? start(DateTime now) {
    if (this == all) return null;
    if (days > 0) {
      return DateTime(
        now.year,
        now.month,
        now.day - days + 1,
      ).millisecondsSinceEpoch;
    }
    final targetMonth = DateTime(now.year, now.month - months);
    final lastDay = DateUtils.getDaysInMonth(
      targetMonth.year,
      targetMonth.month,
    );
    final day = now.day > lastDay ? lastDay : now.day;
    return DateTime(
      targetMonth.year,
      targetMonth.month,
      day,
    ).millisecondsSinceEpoch;
  }
}

class DefaultSmsPanel extends StatefulWidget {
  const DefaultSmsPanel({
    super.key,
    this.onCompose,
    this.onOpenComposer,
    this.showRoleSwitch = true,
  }) : searchFolder = null,
       searchText = '',
       searchHeader = null,
       searchUnreadOnly = false,
       searchRoleHeld = false;

  const DefaultSmsPanel.search({
    super.key,
    required OwnerSmsInboxFolder this.searchFolder,
    required this.searchText,
    required Widget this.searchHeader,
    required this.searchUnreadOnly,
    required this.searchRoleHeld,
  }) : onCompose = null,
       onOpenComposer = null,
       showRoleSwitch = false;

  final VoidCallback? onCompose;
  final ValueChanged<int>? onOpenComposer;
  final bool showRoleSwitch;
  final OwnerSmsInboxFolder? searchFolder;
  final String searchText;
  final Widget? searchHeader;
  final bool searchUnreadOnly;
  final bool searchRoleHeld;

  @override
  State<DefaultSmsPanel> createState() => _DefaultSmsPanelState();
}

class _DefaultSmsPanelState extends State<DefaultSmsPanel> {
  final _api = OwnerMessagingApi();
  final _search = TextEditingController();
  late final AppLifecycleListener _lifecycle;
  OwnerMessagingStatus? _status;
  OwnerSmsInboxPage? _page;
  OwnerSmsInboxQuery? _applied;
  final _pageStarts = <OwnerSmsInboxCursor?>[null];
  int _pageNumber = 0;
  int _slot = 0;
  _SmsDateRange _date = _SmsDateRange.all;
  bool _newestFirst = true;
  bool _unreadOnly = false;
  bool _loading = false;
  OwnerSmsInboxFolder _folder = OwnerSmsInboxFolder.inbox;
  String? _label;
  bool _selecting = false;
  int? _opened;
  DialogRoute<bool>? _deleteDialog;
  final _selected = <int>{};
  String? _notice;
  int _inboxEpoch = 0;

  bool get _showingSent => _folder == OwnerSmsInboxFolder.sent;
  bool get _embedded => widget.searchFolder != null;
  bool get _roleHeld =>
      _embedded ? widget.searchRoleHeld : _status?.roleHeld == true;

  @override
  void initState() {
    super.initState();
    _lifecycle = AppLifecycleListener(
      onResume: () {
        if (_embedded) {
          unawaited(_loadInbox());
        } else {
          unawaited(_refresh());
        }
      },
      onInactive: () => setState(_clearInbox),
    );
    if (widget.searchFolder case final folder?) {
      _folder = folder;
      unawaited(_loadInbox());
    } else {
      unawaited(_refresh());
    }
  }

  @override
  void didUpdateWidget(DefaultSmsPanel oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (widget.searchFolder case final folder?
        when folder != oldWidget.searchFolder ||
            widget.searchText != oldWidget.searchText ||
            widget.searchUnreadOnly != oldWidget.searchUnreadOnly) {
      _folder = folder;
      _page = null;
      if (_showingSent) _label = null;
      unawaited(_loadInbox(supersede: true));
    }
  }

  @override
  void dispose() {
    _lifecycle.dispose();
    _search.dispose();
    _dismissDeleteDialog();
    super.dispose();
  }

  Future<void> _refresh() async {
    OwnerMessagingStatus? status;
    try {
      status = await _api.inspect();
    } on PlatformException {
      // The role profile is optional.
    }
    if (!mounted) return;
    setState(() {
      _status = status;
      if (status?.roleHeld != true) _clearInbox();
    });
  }

  Future<void> _reviewCallReply(String id, ValueChanged<int> open) async {
    int? revision;
    try {
      revision = await _api.reviewCallReply(id);
    } on PlatformException {
      // The owner may have switched messaging apps while the request was pending.
    }
    if (!mounted) return;
    if (revision != null) {
      setState(_clearInbox);
      open(revision);
    } else {
      setState(() => _notice = 'This call reply is no longer available.');
      await _refresh();
    }
  }

  void _clearInbox() {
    _inboxEpoch++;
    _loading = false;
    _page = null;
    _applied = null;
    _pageStarts
      ..clear()
      ..add(null);
    _pageNumber = 0;
    _search.clear();
    _folder = widget.searchFolder ?? OwnerSmsInboxFolder.inbox;
    _label = null;
    _notice = null;
    _dismissDeleteDialog();
    _clearSelection();
  }

  void _dismissDeleteDialog() {
    final review = _deleteDialog;
    if (review != null) {
      scheduleMicrotask(() {
        if (review.isActive) review.navigator?.removeRoute(review, false);
      });
    }
  }

  void _clearSelection() {
    _selecting = false;
    _opened = null;
    _selected.clear();
  }

  Future<void> _loadInbox({
    int step = 0,
    String? notice,
    bool supersede = false,
  }) async {
    if (_loading && !supersede) return;
    final pageNumber = step == 0 ? 0 : _pageNumber + step;
    final after = switch (step) {
      1 => _page?.next,
      -1 => _pageStarts[pageNumber],
      _ => null,
    };
    final now = DateTime.now();
    final query = step == 0
        ? OwnerSmsInboxQuery(
            search: _embedded ? widget.searchText : _search.text.trim(),
            newestFirst: _newestFirst,
            unreadOnly:
                !_showingSent &&
                (_embedded ? widget.searchUnreadOnly : _unreadOnly),
            folder: _folder,
            label: _label,
            slot: _slot == 0 ? null : _slot,
            since: _date.start(now),
          )
        : _applied!;
    final epoch = ++_inboxEpoch;
    setState(() {
      _loading = true;
      _clearSelection();
    });
    OwnerSmsInboxPage? page;
    try {
      page = await _api.inbox(query..after = after);
    } on PlatformException {
      // A read failure clears any previously displayed inbox preview.
    }
    if (!mounted || epoch != _inboxEpoch) return;
    if (page != null && _label != null && !page.labels.contains(_label)) {
      setState(() {
        _loading = false;
        _label = null;
      });
      await _loadInbox(notice: notice);
      return;
    }
    setState(() {
      _loading = false;
      _page = page;
      _applied = query;
      if (step == 0) {
        _pageStarts
          ..clear()
          ..add(null);
      } else if (pageNumber == _pageStarts.length) {
        _pageStarts.add(after);
      }
      _pageNumber = pageNumber;
      _notice = page == null
          ? _embedded
                ? 'SMS history is unavailable. Check SMS access and pull down to try again.'
                : 'SMS history is unavailable. Check that AndHub is the default app.'
          : notice;
    });
  }

  Future<String?> _newLabel() async {
    var name = '';
    return showDialog<String>(
      context: context,
      builder: (context) => AlertDialog(
        title: const Text('Add label'),
        content: TextField(
          autofocus: true,
          maxLength: 32,
          textCapitalization: TextCapitalization.sentences,
          decoration: const InputDecoration(labelText: 'Label name'),
          onChanged: (value) => name = value.trim(),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context),
            child: const Text('Cancel'),
          ),
          FilledButton(
            onPressed: () {
              if (name.isNotEmpty) Navigator.pop(context, name);
            },
            child: const Text('Apply label'),
          ),
        ],
      ),
    );
  }

  Future<String?> _labelToRemove(List<OwnerIncomingSms> rows) =>
      showDialog<String>(
        context: context,
        builder: (context) => SimpleDialog(
          title: const Text('Remove label'),
          children: [
            for (final name in rows.expand((row) => row.labels).toSet())
              SimpleDialogOption(
                onPressed: () => Navigator.pop(context, name),
                child: Text(name),
              ),
          ],
        ),
      );

  Future<void> _organize(
    List<OwnerIncomingSms> rows,
    OwnerSmsInboxAction action,
  ) async {
    if (_loading || rows.isEmpty) return;
    final epoch = _inboxEpoch;
    final label = switch (action) {
      OwnerSmsInboxAction.addLabel => await _newLabel(),
      OwnerSmsInboxAction.removeLabel => await _labelToRemove(rows),
      _ => null,
    };
    if (!mounted || _loading || epoch != _inboxEpoch) return;
    if (label == null &&
        (action == OwnerSmsInboxAction.addLabel ||
            action == OwnerSmsInboxAction.removeLabel)) {
      return;
    }
    await _applyEdit(
      rows.length,
      () => _api.organize(rows.map((row) => row.ref).toList(), action, label),
    );
  }

  bool _isCurrent(int epoch) => mounted && epoch == _inboxEpoch;

  Future<void> _applyEdit(
    int count,
    Future<bool> Function() change, {
    String? success,
  }) async {
    final epoch = _inboxEpoch;
    setState(() => _loading = true);
    var saved = false;
    try {
      saved = await change();
    } on PlatformException {
      // Native storage or the owner inbox may be unavailable.
    }
    if (!_isCurrent(epoch)) return;
    setState(() => _loading = false);
    await _loadInbox(
      notice: saved ? success ?? 'Updated ${_messageCount(count)}.' : 'Could not update the selection. Review the current inbox before trying again.',
    );
  }

  String _messageCount(int count) =>
      count == 1 ? '1 message' : '$count messages';

  Future<void> _setRead(List<OwnerIncomingSms> rows, bool read) async {
    if (_loading || rows.isEmpty) return;
    if (!_roleHeld) {
      setState(
        () =>
            _notice = 'Make AndHub your default SMS app to change read status.',
      );
      return;
    }
    await _applyEdit(
      rows.length,
      () => _api.setRead(rows.map((row) => row.ref).toList(), read),
      success:
          'Marked ${_messageCount(rows.length)} as ${read ? 'read' : 'unread'}.',
    );
  }

  Future<void> _delete(List<OwnerIncomingSms> rows) async {
    if (_loading || rows.isEmpty) return;
    if (!_roleHeld) {
      setState(
        () => _notice = 'Make AndHub your default SMS app to delete messages.',
      );
      return;
    }
    final epoch = _inboxEpoch;
    setState(() => _loading = true);
    OwnerSmsDeleteReview? review;
    bool? deleted;
    try {
      review = await _api.prepareDelete(rows.map((row) => row.ref).toList());
      if (!_isCurrent(epoch)) return;
      if (review == null || review.count != rows.length) {
        deleted = false;
      } else if (await _confirmDeletion(review.count) && _isCurrent(epoch)) {
        deleted = await _api.confirmDelete(review.id);
      }
    } on PlatformException {
      deleted = false;
    } finally {
      if (review != null && deleted != true) {
        try {
          await _api.cancelDelete(review.id);
        } on PlatformException {
          // The native review expires and is invalidated when focus is lost.
        }
      }
    }
    if (!_isCurrent(epoch)) return;
    setState(() => _loading = false);
    if (deleted != null) {
      await _loadInbox(
        notice: deleted ? 'Deleted ${_messageCount(rows.length)}.' : 'Could not confirm deletion for the full selection. Check the inbox before trying again.',
      );
    }
  }

  Future<bool> _confirmDeletion(int count) async {
    final route = DialogRoute<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: Text('Delete ${_messageCount(count)}?'),
        content: const Text(
          'This permanently removes the selected SMS from this phone.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('Cancel'),
          ),
          FilledButton(
            style: FilledButton.styleFrom(
              backgroundColor: Theme.of(context).colorScheme.error,
              foregroundColor: Theme.of(context).colorScheme.onError,
            ),
            onPressed: () => Navigator.pop(context, true),
            child: const Text('Delete permanently'),
          ),
        ],
      ),
    );
    setState(() => _deleteDialog = route);
    try {
      return await Navigator.of(context, rootNavigator: true).push(route) ==
          true;
    } finally {
      if (mounted) setState(() => _deleteDialog = null);
    }
  }

  Widget _actions(List<OwnerIncomingSms> rows, {required bool bulk}) {
    final organization = <OwnerSmsInboxAction, String>{
      if (rows.any((row) => !row.pinned)) OwnerSmsInboxAction.pin: 'Pin',
      if (rows.any((row) => row.pinned)) OwnerSmsInboxAction.unpin: 'Unpin',
      if (_folder == OwnerSmsInboxFolder.archived)
        OwnerSmsInboxAction.restore: 'Restore to inbox'
      else
        OwnerSmsInboxAction.archive: 'Archive',
      OwnerSmsInboxAction.addLabel: 'Add label',
      if (rows.any((row) => row.labels.isNotEmpty))
        OwnerSmsInboxAction.removeLabel: 'Remove label',
    };
    return PopupMenuButton<VoidCallback>(
      enabled: !_loading && rows.isNotEmpty,
      tooltip: bulk ? 'Selected message actions' : 'Message actions',
      onSelected: (action) => action(),
      itemBuilder: (_) => [
        if (rows.any((row) => row.unread))
          PopupMenuItem(
            value: () => unawaited(_setRead(rows, true)),
            child: const Text('Mark as read'),
          ),
        if (rows.any((row) => !row.unread))
          PopupMenuItem(
            value: () => unawaited(_setRead(rows, false)),
            child: const Text('Mark as unread'),
          ),
        for (final entry in organization.entries)
          PopupMenuItem(
            value: () => unawaited(_organize(rows, entry.key)),
            child: Text(entry.value),
          ),
        const PopupMenuDivider(),
        PopupMenuItem(
          value: () => unawaited(_delete(rows)),
          child: const Text('Delete'),
        ),
      ],
    );
  }

  Widget _message(OwnerIncomingSms row) {
    final id = row.ref.rowId;
    final opened = _opened == id;
    final outgoing = _applied?.folder == OwnerSmsInboxFolder.sent;
    final sender = outgoing
        ? (row.sender.isEmpty ? 'Unknown recipient' : 'To ${row.sender}')
        : (row.sender.isEmpty ? 'Unknown sender' : row.sender);
    final metadata = [
      if (opened) context.localTime(row.receivedAt),
      if (row.pinned) 'Pinned message',
      if (row.labels.isNotEmpty) 'Labels: ${row.labels.join(', ')}',
    ];
    void toggleSelection() {
      setState(() {
        if (!_selected.remove(id)) _selected.add(id);
      });
    }

    return OwnerSmsCard(
      title: sender,
      preview: row.body,
      timestamp: row.receivedAt,
      slot: row.slot,
      unread: row.unread ? 1 : 0,
      expanded: opened,
      details: metadata.isEmpty ? null : metadata.join(' · '),
      selection: _selecting
          ? Checkbox(
              semanticLabel: 'Select message from $sender',
              value: _selected.contains(id),
              onChanged: _loading ? null : (_) => toggleSelection(),
            )
          : null,
      actions: outgoing || _selecting ? null : _actions([row], bulk: false),
      onTap: _loading
          ? null
          : _selecting
          ? toggleSelection
          : () => setState(() => _opened = opened ? null : id),
      onLongPress: _loading || outgoing || _selecting
          ? null
          : () => setState(() {
              _opened = null;
              _selecting = true;
              _selected.add(id);
            }),
    );
  }

  Widget? _labelFilter(
    OwnerSmsInboxPage page, {
    TextStyle? style,
    double iconSize = 24,
  }) {
    if (_showingSent || page.labels.isEmpty) return null;
    return DropdownButton<String>(
      value: page.labels.contains(_label) ? _label! : '',
      style: style,
      iconSize: iconSize,
      items: [
        const DropdownMenuItem(value: '', child: Text('All labels')),
        for (final name in page.labels)
          DropdownMenuItem(value: name, child: Text(name)),
      ],
      onChanged: _loading
          ? null
          : (value) {
              setState(() => _label = value == '' ? null : value);
              unawaited(_loadInbox());
            },
    );
  }

  Widget _messageFilters(OwnerSmsInboxPage page) {
    final style = _embedded
        ? Theme.of(context).textTheme.labelSmall?.copyWith(letterSpacing: 0)
        : null;
    final iconSize = _embedded ? 16.0 : 24.0;
    final controls = <Widget>[
      if (_embedded) ?_labelFilter(page, style: style, iconSize: iconSize),
      DropdownButton<int>(
        value: _slot,
        style: style,
        iconSize: iconSize,
        items: const [
          DropdownMenuItem(value: 0, child: Text('All SIMs')),
          DropdownMenuItem(value: 1, child: Text('SIM 1 only')),
          DropdownMenuItem(value: 2, child: Text('SIM 2 only')),
        ],
        onChanged: _loading
            ? null
            : (slot) {
                setState(() => _slot = slot!);
                unawaited(_loadInbox());
              },
      ),
      DropdownButton<_SmsDateRange>(
        value: _date,
        style: style,
        iconSize: iconSize,
        items: [
          for (final range in _SmsDateRange.values)
            DropdownMenuItem(value: range, child: Text(range.label)),
        ],
        onChanged: _loading
            ? null
            : (range) {
                if (range == null) return;
                setState(() => _date = range);
                unawaited(_loadInbox());
              },
      ),
      DropdownButton<bool>(
        value: _newestFirst,
        style: style,
        iconSize: iconSize,
        items: const [
          DropdownMenuItem(value: true, child: Text('Newest first')),
          DropdownMenuItem(value: false, child: Text('Oldest first')),
        ],
        onChanged: _loading
            ? null
            : (newest) {
                setState(() => _newestFirst = newest!);
                unawaited(_loadInbox());
              },
      ),
      if (!_embedded && !_showingSent)
        FilterChip(
          label: const Text('Unread only'),
          selected: _unreadOnly,
          onSelected: _loading
              ? null
              : (flag) {
                  setState(() => _unreadOnly = flag);
                  unawaited(_loadInbox());
                },
        ),
    ];
    if (_embedded) {
      return SingleChildScrollView(
        scrollDirection: Axis.horizontal,
        child: Row(spacing: 6, children: controls),
      );
    }
    return Wrap(
      spacing: 12,
      crossAxisAlignment: WrapCrossAlignment.center,
      children: controls,
    );
  }

  List<Widget> _results(OwnerSmsInboxPage page) => [
    if (!_embedded) ...[
      Wrap(
        spacing: 8,
        children: [
          for (final (folder, title) in const [
            (OwnerSmsInboxFolder.inbox, 'Inbox'),
            (OwnerSmsInboxFolder.sent, 'Sent'),
            (OwnerSmsInboxFolder.pinned, 'Pinned'),
            (OwnerSmsInboxFolder.archived, 'Archived'),
          ])
            ChoiceChip(
              label: Text(title),
              selected: _folder == folder,
              onSelected: _loading || _folder == folder
                  ? null
                  : (_) {
                      setState(() {
                        _folder = folder;
                        if (_showingSent) _label = null;
                      });
                      unawaited(_loadInbox());
                    },
            ),
          ?_labelFilter(page),
        ],
      ),
      TextField(
        controller: _search,
        maxLength: 128,
        enabled: !_loading,
        textInputAction: TextInputAction.search,
        onSubmitted: (_) => _loadInbox(),
        decoration: InputDecoration(
          labelText: _showingSent
              ? 'Search recipient or message'
              : 'Search sender or message',
          counterText: '',
          suffixIcon: IconButton(
            tooltip: 'Search SMS',
            onPressed: _loading ? null : () => _loadInbox(),
            icon: const Icon(Icons.search),
          ),
        ),
      ),
    ],
    _messageFilters(page),
    if (!_loading)
      OwnerSmsResultSummary(
        count: page.rows.length,
        paged: _pageNumber > 0 || page.next != null,
      ),
    if (page.rows.isEmpty && !_loading)
      Text(
        _showingSent
            ? 'No sent SMS match the current view.'
            : 'No incoming SMS match the current view.',
      ),
    if (page.rows.isNotEmpty && !_showingSent)
      Wrap(
        spacing: 8,
        crossAxisAlignment: WrapCrossAlignment.center,
        children: [
          TextButton(
            onPressed: _loading
                ? null
                : () => setState(() {
                    if (_selecting) {
                      _clearSelection();
                    } else {
                      _selecting = true;
                    }
                  }),
            child: Text(_selecting ? 'Cancel selection' : 'Select messages'),
          ),
          if (_selecting) ...[
            TextButton(
              onPressed: _loading || _selected.length == page.rows.length
                  ? null
                  : () => setState(
                      () => _selected.addAll(
                        page.rows.map((row) => row.ref.rowId),
                      ),
                    ),
              child: const Text('Select page'),
            ),
            Text('${_selected.length} selected'),
            _actions(
              page.rows
                  .where((row) => _selected.contains(row.ref.rowId))
                  .toList(),
              bulk: true,
            ),
          ],
        ],
      ),
    for (final row in page.rows) _message(row),
    if (_pageNumber > 0 || page.next != null)
      OwnerSmsPagination(
        page: _pageNumber + 1,
        previous: _loading || _pageNumber == 0
            ? null
            : () => _loadInbox(step: -1),
        next: _loading || page.next == null ? null : () => _loadInbox(step: 1),
      ),
  ];

  @override
  Widget build(BuildContext context) {
    if (_embedded) {
      return RefreshIndicator(
        onRefresh: _loadInbox,
        child: OwnerList(
          storageKey: 'sms-search-messages',
          physics: const AlwaysScrollableScrollPhysics(),
          children: [
            widget.searchHeader!,
            if (_notice case final notice?)
              Semantics(liveRegion: true, child: Text(notice)),
            if (_loading && _deleteDialog == null)
              const LinearProgressIndicator(),
            if (_page case final page?) ..._results(page),
          ],
        ),
      );
    }
    final status = _status;
    if (status == null) return const SizedBox.shrink();
    return OwnerPanel(
      children: [
        const OwnerHeading('Default SMS app'),
        if (_notice case final notice?)
          Semantics(liveRegion: true, child: Text(notice)),
        if (!status.roleHeld) ...[
          const Text(
            'Use AndHub to test SMS reception, then switch back to your usual messaging app. Use your usual app for MMS.',
          ),
          FilledButton(
            onPressed: () async {
              if (!await _api.requestRole() && mounted) {
                setState(
                  () =>
                      _notice = 'Android’s default SMS prompt is unavailable.',
                );
              }
            },
            child: const Text('Make AndHub the default SMS app'),
          ),
        ] else ...[
          Text(
            status.receiveGranted
                ? 'AndHub is receiving SMS'
                : 'SMS reception permission is unavailable',
          ),
          if (status.callReplyId case final id?)
            if (widget.onOpenComposer case final open?)
              FilledButton.icon(
                onPressed: () => _reviewCallReply(id, open),
                icon: const Icon(Icons.reply),
                label: const Text('Review call reply'),
              ),
          Wrap(
            spacing: 8,
            children: [
              if (widget.onCompose case final compose?)
                FilledButton.icon(
                  onPressed: _loading
                      ? null
                      : () {
                          setState(_clearInbox);
                          compose();
                        },
                  icon: const Icon(Icons.edit_outlined),
                  label: const Text('New message'),
                ),
              FilledButton(
                onPressed: _loading ? null : () => _loadInbox(),
                child: const Text('Read SMS inbox'),
              ),
              if (widget.showRoleSwitch)
                OutlinedButton(
                  onPressed: () async {
                    if (!await _api.openDefaultApps() && mounted) {
                      setState(
                        () => _notice = 'Open Default apps in Android Settings to switch your SMS app.',
                      );
                    }
                  },
                  child: const Text('Switch default SMS app'),
                ),
              if (!status.notifications)
                TextButton(
                  onPressed: _api.requestNotifications,
                  child: const Text('Allow SMS notifications'),
                ),
            ],
          ),
          if (_loading && _deleteDialog == null)
            const LinearProgressIndicator(),
          if (_page case final page?) ..._results(page),
        ],
      ],
    );
  }
}
