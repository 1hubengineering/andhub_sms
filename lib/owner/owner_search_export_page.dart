import 'dart:async';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'owner_foundation.g.dart';
import 'owner_widgets.dart';
import 'sender_scope_picker.dart';

enum _ExportDate {
  all('All dates'),
  today('Today', days: 1),
  week('Last 7 days', days: 7),
  month('Last 30 days', days: 30),
  quarter('Last 3 months', months: 3),
  halfYear('Last 6 months', months: 6),
  year('Last 12 months', months: 12),
  custom('Custom range');

  const _ExportDate(this.label, {this.days = 0, this.months = 0});

  final String label;
  final int days;
  final int months;

  int? startMillis(DateTime now, DateTimeRange? customRange) {
    if (this == all) return null;
    if (this == custom) return customRange?.start.millisecondsSinceEpoch;
    if (days > 0) {
      return DateTime(
        now.year,
        now.month,
        now.day - days + 1,
      ).millisecondsSinceEpoch;
    }
    final month = DateTime(now.year, now.month - months);
    final lastDay = DateUtils.getDaysInMonth(month.year, month.month);
    final day = now.day > lastDay ? lastDay : now.day;
    return DateTime(month.year, month.month, day).millisecondsSinceEpoch;
  }

  int? endMillis(DateTime now, DateTimeRange? customRange) {
    final endDay = this == custom
        ? customRange?.end
        : this == today
        ? now
        : null;
    return endDay == null
        ? null
        : DateTime(
            endDay.year,
            endDay.month,
            endDay.day + 1,
          ).millisecondsSinceEpoch;
  }
}

class OwnerSearchExportPage extends StatefulWidget {
  const OwnerSearchExportPage({super.key});

  @override
  State<OwnerSearchExportPage> createState() => _OwnerSearchExportPageState();
}

class _OwnerSearchExportPageState extends State<OwnerSearchExportPage> {
  static const _pageSize = 10;
  static const _directions = {
    'both': 'Both directions',
    'incoming': 'Incoming',
    'outgoing': 'Outgoing',
  };
  static const _formats = {
    'json': 'Save JSON',
    'csv': 'Export CSV',
    'xlsx': 'Export Excel',
  };

  final _api = OwnerExportApi();
  final _messaging = OwnerMessagingApi();
  final _keyword = TextEditingController();
  final _excluded = TextEditingController();
  final _label = TextEditingController();
  final _resultsStart = GlobalKey();
  final _selectionKeys = <String>{};
  late final AppLifecycleListener _lifecycle;

  List<String> _senders = const [];
  List<String> _labels = const [];
  bool _senderPending = false;
  bool _filtersOpen = true;
  String _keywordMode = 'phrase';
  bool _regex = false;
  String _direction = 'both';
  String? _sim;
  _ExportDate _date = _ExportDate.all;
  DateTimeRange? _customRange;
  String _readState = 'all';
  String _organization = 'all';
  bool _oldestFirst = false;

  bool? _readGranted;
  bool _permissionUnavailable = false;
  bool _searching = false;
  bool _exporting = false;
  bool _previewLoading = false;
  bool _copyTooLarge = false;
  bool _includeText = false;
  bool _allMatches = false;
  bool _loadingPage = false;
  bool _expandedPreview = false;
  int _permissionRevision = 0;
  int _queryRevision = 0;
  int _previewRevision = 0;
  int _filterRevision = 0;
  int _page = 0;
  int? _pollingRevision;
  Timer? _progressTimer;
  Future<void>? _pendingClear;
  OwnerExportProgress? _progress;
  OwnerExportSearchResult? _result;
  List<OwnerExportRow> _pageRows = const [];
  OwnerExportPreview? _preview;
  String? _notice;
  String? _keywordError;

  bool get _editable => _readGranted == true && !_searching && !_exporting;
  int get _selectedCount => _allMatches
      ? (_result?.matchCount ?? 0) - _selectionKeys.length
      : _selectionKeys.length;

  OwnerExportSelection get _selection => OwnerExportSelection(
    allMatches: _allMatches,
    keys: _selectionKeys.toList(),
  );

  @override
  void initState() {
    super.initState();
    _lifecycle = AppLifecycleListener(onInactive: _hide, onResume: _inspect);
    unawaited(_inspect());
  }

  @override
  void dispose() {
    _lifecycle.dispose();
    _progressTimer?.cancel();
    _keyword.dispose();
    _excluded.dispose();
    _label.dispose();
    unawaited(_clearNative());
    super.dispose();
  }

  Future<void> _clearNative() async {
    try {
      await _api.clearOwnerExport();
    } on PlatformException {
      // The native lifecycle fence also discards the current query.
    }
  }

  void _resetResults() {
    _queryRevision++;
    _previewRevision++;
    _progressTimer?.cancel();
    _progressTimer = null;
    _progress = null;
    _result = null;
    _selectionKeys.clear();
    _allMatches = false;
    _pageRows = const [];
    _page = 0;
    _includeText = false;
    _preview = null;
    _searching = false;
    _previewLoading = false;
    _copyTooLarge = false;
    _loadingPage = false;
    _expandedPreview = false;
    _notice = null;
    _keywordError = null;
  }

  void _hide() {
    _permissionRevision++;
    setState(() {
      _readGranted = null;
      _labels = const [];
      _filtersOpen = true;
      _resetResults();
    });
  }

  Future<void> _inspect() async {
    final revision = ++_permissionRevision;
    OwnerMessagingStatus? status;
    try {
      status = await _messaging.inspect();
    } on PlatformException {
      // The permission control is unavailable until the next check.
    }
    if (!mounted || revision != _permissionRevision) return;
    setState(() {
      _permissionUnavailable = status == null;
      _readGranted = status?.readGranted == true;
      if (_readGranted == false) {
        _labels = const [];
        _resetResults();
      }
    });
  }

  Future<void> _requestReadAccess() async {
    try {
      await _messaging.requestReadAccess();
    } on PlatformException {
      if (mounted) {
        setState(() => _notice = 'Open Android Settings to allow SMS access.');
      }
    }
    if (mounted) await _inspect();
  }

  void _edit(VoidCallback change) {
    final activeQuery = _result != null || _searching;
    setState(() {
      change();
      _resetResults();
    });
    if (activeQuery) _pendingClear = _clearNative();
  }

  void _resetFilters() {
    FocusScope.of(context).unfocus();
    _edit(() {
      _filterRevision++;
      _filtersOpen = true;
      _keyword.clear();
      _excluded.clear();
      _label.clear();
      _senders = const [];
      _labels = const [];
      _senderPending = false;
      _keywordMode = 'phrase';
      _regex = false;
      _direction = 'both';
      _sim = null;
      _date = _ExportDate.all;
      _customRange = null;
      _readState = 'all';
      _organization = 'all';
      _oldestFirst = false;
    });
  }

  Future<void> _refreshProgress(int revision) async {
    if (_pollingRevision == revision) return;
    _pollingRevision = revision;
    try {
      final progress = await _api.ownerExportProgress();
      if (mounted && _searching && revision == _queryRevision) {
        setState(() => _progress = progress);
      }
    } on PlatformException {
      // A progress update can race with cancellation or query expiry.
    } finally {
      if (_pollingRevision == revision) _pollingRevision = null;
    }
  }

  Future<void> _pickDate(_ExportDate date) async {
    if (date != _ExportDate.custom) {
      _edit(() => _date = date);
      return;
    }
    final now = DateTime.now();
    final range = await showDateRangePicker(
      context: context,
      firstDate: DateTime(1970),
      lastDate: DateTime(now.year, now.month, now.day),
      initialDateRange: _customRange,
      helpText: 'Choose message dates',
    );
    if (!mounted || range == null || !_editable) return;
    _edit(() {
      _date = _ExportDate.custom;
      _customRange = range;
    });
  }

  Future<void> _search() async {
    if (!_editable || _senderPending) return;
    final keyword = _keyword.text.trim();
    if (_regex && keyword.isEmpty) {
      setState(() => _keywordError = 'Enter a regular expression.');
      return;
    }
    FocusScope.of(context).unfocus();
    setState(() {
      _resetResults();
      _searching = true;
      _filtersOpen = false;
    });
    final revision = _queryRevision;
    await _pendingClear;
    if (!mounted || revision != _queryRevision) return;
    _pendingClear = null;
    _progressTimer = Timer.periodic(
      const Duration(milliseconds: 350),
      (_) => unawaited(_refreshProgress(revision)),
    );
    final now = DateTime.now();
    OwnerExportSearchResult? result;
    List<OwnerExportRow> page = const [];
    String? keywordError;
    String? notice;
    try {
      result = await _api.searchOwnerExport(
        OwnerExportQuery(
          senderAddresses: _senders,
          keyword: keyword,
          matchMode: _regex ? 'regex' : _keywordMode,
          excludedKeywords: _excluded.text.trim(),
          direction: _direction,
          startMillis: _date.startMillis(now, _customRange),
          endMillisExclusive: _date.endMillis(now, _customRange),
          simId: _sim,
          unreadFilter: _direction == 'outgoing' ? 'all' : _readState,
          organization: _direction == 'outgoing' ? 'all' : _organization,
          label: _direction == 'outgoing' || _label.text.trim().isEmpty
              ? null
              : _label.text.trim(),
          oldestFirst: _oldestFirst,
        ),
      );
      if (!mounted || revision != _queryRevision) return;
      if (result == null) {
        notice = 'Search did not finish. Check SMS access or try again.';
      } else if (result.matchCount > 0) {
        final firstPage = await _api.pageOwnerExport(0);
        if (firstPage == null) {
          result = null;
          notice = 'Messages changed or SMS access expired. Search again.';
        } else {
          page = firstPage;
        }
      }
    } on PlatformException catch (error) {
      result = null;
      if (error.code == 'invalid_regex') {
        keywordError = 'This expression is invalid or uses unsupported syntax.';
      } else {
        notice = switch (error.code) {
          'invalid_query' => 'Check the search filters and try again.',
          'source_changed' =>
            'Messages changed or SMS access expired. Search again.',
          _ => 'Could not search messages. Try again.',
        };
      }
    }
    if (!mounted || revision != _queryRevision) return;
    _progressTimer?.cancel();
    _progressTimer = null;
    setState(() {
      _searching = false;
      _result = result;
      _pageRows = page;
      _keywordError = keywordError;
      _notice = notice;
      _filtersOpen = result == null;
      if (result != null) {
        _labels = result.labels;
      }
    });
  }

  Future<void> _reviewSelection(VoidCallback change) async {
    if (_result == null || _exporting) return;
    final revision = ++_previewRevision;
    setState(() {
      change();
      _preview = null;
      _notice = null;
      _copyTooLarge = false;
      _previewLoading = _selectedCount > 0;
    });
    if (!_previewLoading) return;
    OwnerExportPreview? preview;
    try {
      preview = await _api.previewOwnerExport(_selection, _includeText);
    } on PlatformException {
      // The projection may have expired while the request was in progress.
    }
    if (!mounted || revision != _previewRevision) return;
    setState(() {
      _preview = preview;
      _previewLoading = false;
      if (preview == null) {
        _resetResults();
        _filtersOpen = true;
        _notice = 'Messages changed or SMS access expired. Search again.';
      }
    });
  }

  Future<void> _export(String? format) async {
    if (_preview == null || _readGranted != true || _exporting) return;
    final selection = _selection;
    final includeText = _includeText;
    setState(() => _exporting = true);
    bool completed = false;
    bool tooLarge = false;
    String? errorMessage;
    try {
      completed = format == null
          ? await _api.copyOwnerExport(selection, includeText)
          : await _api.saveOwnerExport(format, selection, includeText);
    } on PlatformException catch (error) {
      tooLarge = error.code == 'export_too_large';
      errorMessage = switch (error.code) {
        'source_changed' =>
          'Messages changed or SMS access expired. Search again.',
        'export_incomplete' =>
          'The export is incomplete. Remove the partial file and search again.',
        _ => null,
      };
    }
    if (!mounted) return;
    setState(() {
      _exporting = false;
      if (tooLarge && _preview != null) {
        _copyTooLarge = true;
      } else if (!completed && (format == null || errorMessage != null)) {
        _resetResults();
        _filtersOpen = true;
        _notice =
            errorMessage ?? 'Could not copy the JSON. Run the search again.';
      }
    });
    if (completed || format != null) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            !completed
                ? errorMessage ?? 'No file was saved.'
                : format == null
                ? 'JSON copied.'
                : 'Export saved.',
          ),
        ),
      );
    }
  }

  Future<void> _changePage(int next) async {
    final revision = _queryRevision;
    setState(() => _loadingPage = true);
    List<OwnerExportRow>? rows;
    try {
      rows = await _api.pageOwnerExport(next * _pageSize);
    } on PlatformException {
      // The current query can expire or a provider row can change.
    }
    if (!mounted || revision != _queryRevision) return;
    setState(() {
      _loadingPage = false;
      if (rows == null) {
        _resetResults();
        _filtersOpen = true;
        _notice = 'Messages changed or SMS access expired. Search again.';
      } else {
        _pageRows = rows;
        _page = next;
      }
    });
    if (rows == null) return;
    final anchor = _resultsStart.currentContext;
    if (anchor != null && anchor.mounted) {
      unawaited(Scrollable.ensureVisible(anchor));
    }
  }

  void _closePreview() => setState(() => _expandedPreview = false);

  @override
  Widget build(BuildContext context) {
    final expanded = _expandedPreview ? _preview : null;
    return PopScope(
      canPop: expanded == null,
      onPopInvokedWithResult: (didPop, _) {
        if (!didPop && _expandedPreview) _closePreview();
      },
      child: Scaffold(
        appBar: AppBar(
          title: Text(expanded == null ? 'Search & Export' : 'JSON preview'),
          leading: expanded == null
              ? null
              : IconButton(
                  onPressed: _closePreview,
                  tooltip: 'Close JSON preview',
                  icon: const Icon(Icons.close),
                ),
        ),
        body: SafeArea(
          child: expanded == null ? _searchBody() : _expandedJson(expanded),
        ),
      ),
    );
  }

  Widget _searchBody() => OwnerList(
    storageKey: 'owner-search-export',
    children: [
      if (_readGranted == false)
        OwnerPanel(
          children: [
            Text(
              _permissionUnavailable
                  ? 'AndHub could not check SMS access.'
                  : 'Allow SMS access to search messages on this phone.',
            ),
            const SizedBox(height: 8),
            FilledButton(
              onPressed: _permissionUnavailable ? _inspect : _requestReadAccess,
              child: Text(
                _permissionUnavailable ? 'Check again' : 'Allow SMS access',
              ),
            ),
          ],
        ),
      if (_readGranted == null || _searching || _loadingPage || _exporting)
        const LinearProgressIndicator(),
      _filters(),
      if (_notice case final notice?)
        Semantics(liveRegion: true, child: Text(notice)),
      if (_result case final result?) ...[
        _matching(result),
        if (_selectedCount > 0) _exportPanel(),
      ],
    ],
  );

  Widget _filters() => OwnerPanel(
    children: [
      ListTile(
        dense: true,
        contentPadding: EdgeInsets.zero,
        title: const OwnerHeading('Filters'),
        subtitle: _filtersOpen ? null : Text(_filterSummary()),
        trailing: Icon(_filtersOpen ? Icons.expand_less : Icons.expand_more),
        onTap: _searching || _exporting
            ? null
            : () => setState(() => _filtersOpen = !_filtersOpen),
      ),
      Wrap(
        spacing: 8,
        runSpacing: 4,
        children: [
          TextButton.icon(
            onPressed: _exporting ? null : _resetFilters,
            icon: const Icon(Icons.restart_alt),
            label: const Text('Reset filters'),
          ),
          if (_searching)
            TextButton.icon(
              onPressed: () => _edit(() => _filtersOpen = true),
              icon: const Icon(Icons.close),
              label: const Text('Cancel search'),
            ),
        ],
      ),
      if (_searching)
        Semantics(
          liveRegion: true,
          child: Text(switch (_progress) {
            final progress? =>
              '${progress.scanned} checked · ${progress.matched} matched',
            null => 'Checking messages…',
          }),
        ),
      Visibility(
        visible: _filtersOpen,
        maintainState: true,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            TextField(
              controller: _keyword,
              enabled: _editable,
              maxLength: _regex ? 128 : 256,
              textInputAction: TextInputAction.search,
              onSubmitted: (_) => _search(),
              onChanged: (_) => _edit(() {}),
              autocorrect: !_regex,
              enableSuggestions: !_regex,
              decoration: InputDecoration(
                labelText: _regex ? 'Regular expression' : 'Keywords',
                errorText: _keywordError,
                counterText: '',
              ),
            ),
            SwitchListTile(
              contentPadding: EdgeInsets.zero,
              title: const Text('Regex'),
              subtitle: _regex
                  ? const Text('Match a pattern in message text')
                  : null,
              value: _regex,
              onChanged: _editable
                  ? (value) => _edit(() => _regex = value)
                  : null,
            ),
            if (!_regex)
              _filter<String>('Keyword match', _keywordMode, const {
                'phrase': 'Exact phrase',
                'any': 'Any term',
                'all': 'All terms',
              }, (value) => _edit(() => _keywordMode = value ?? 'phrase')),
            ExpansionTile(
              key: PageStorageKey(('senders', _filterRevision)),
              tilePadding: EdgeInsets.zero,
              childrenPadding: const EdgeInsets.only(bottom: 12),
              maintainState: true,
              title: const Text('Senders and contacts'),
              subtitle: Text(
                _senders.isEmpty
                    ? 'Any sender or recipient'
                    : '${_senders.length} selected',
              ),
              children: [
                SenderScopePicker(
                  initial: const [],
                  enabled: _editable,
                  fieldLabel: 'Phone number or sender ID',
                  onChanged: (values) => _edit(() => _senders = values),
                  onEntryPending: (pending) =>
                      setState(() => _senderPending = pending),
                ),
              ],
            ),
            Wrap(
              spacing: 12,
              runSpacing: 8,
              children: [
                _filter<String>(
                  'Direction',
                  _direction,
                  _directions,
                  (value) => _edit(() => _direction = value ?? 'both'),
                ),
                _filter<_ExportDate>(
                  'Dates',
                  _date,
                  {for (final date in _ExportDate.values) date: date.label},
                  (value) {
                    if (value != null) unawaited(_pickDate(value));
                  },
                ),
                _filter<String>('SIM', _sim ?? '', const {
                  '': 'All SIMs',
                  '1': 'SIM 1 only',
                  '2': 'SIM 2 only',
                }, (value) => _edit(() => _sim = value == '' ? null : value)),
              ],
            ),
            if (_customRange case final range? when _date == _ExportDate.custom)
              TextButton(
                onPressed: _editable
                    ? () => _pickDate(_ExportDate.custom)
                    : null,
                child: Text(_rangeLabel(range)),
              ),
            ExpansionTile(
              key: PageStorageKey(('advanced', _filterRevision)),
              tilePadding: EdgeInsets.zero,
              childrenPadding: const EdgeInsets.only(bottom: 12),
              maintainState: true,
              title: const Text('More filters'),
              children: [_advancedFilters()],
            ),
            if (_senderPending)
              const Padding(
                padding: EdgeInsets.only(bottom: 8),
                child: Text(
                  'Add or clear the sender you entered before searching.',
                ),
              ),
            FilledButton.icon(
              onPressed: _editable && !_senderPending ? _search : null,
              icon: const Icon(Icons.search),
              label: const Text('Search messages'),
            ),
          ],
        ),
      ),
    ],
  );

  String _filterSummary() {
    final incomingFilters =
        _direction != 'outgoing' &&
        (_readState != 'all' ||
            _organization != 'all' ||
            _label.text.trim().isNotEmpty);
    return [
      if (_senders.isNotEmpty) '${_senders.length} senders',
      if (_keyword.text.trim().isNotEmpty) _regex ? 'Regex' : 'Keywords',
      _directions[_direction]!,
      if (_date == _ExportDate.custom && _customRange != null)
        _rangeLabel(_customRange!)
      else
        _date.label,
      if (_sim case final sim?) 'SIM $sim',
      if (incomingFilters) 'Inbox filters',
      if (_excluded.text.trim().isNotEmpty) 'Excluded words',
      if (_oldestFirst) 'Oldest first',
    ].join(' · ');
  }

  String _rangeLabel(DateTimeRange range) {
    final dates = MaterialLocalizations.of(context);
    return '${dates.formatCompactDate(range.start)} – ${dates.formatCompactDate(range.end)}';
  }

  Widget _filter<T>(
    String label,
    T value,
    Map<T, String> options,
    ValueChanged<T?> onChanged, {
    bool enabled = true,
  }) => SizedBox(
    width: 176,
    child: InputDecorator(
      decoration: InputDecoration(labelText: label),
      child: DropdownButtonHideUnderline(
        child: DropdownButton<T>(
          value: value,
          isExpanded: true,
          onChanged: enabled && _editable ? onChanged : null,
          items: [
            for (final entry in options.entries)
              DropdownMenuItem<T>(
                value: entry.key,
                child: Text(
                  entry.value,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                ),
              ),
          ],
        ),
      ),
    ),
  );

  Widget _advancedFilters() {
    final incoming = _direction != 'outgoing';
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        TextField(
          controller: _excluded,
          enabled: _editable,
          maxLength: 128,
          onChanged: (_) => _edit(() {}),
          decoration: const InputDecoration(
            labelText: 'Exclude words',
            helperText: 'Separate words with spaces',
            counterText: '',
          ),
        ),
        const SizedBox(height: 8),
        Wrap(
          spacing: 12,
          runSpacing: 8,
          children: [
            _filter<bool>('Sort', _oldestFirst, const {
              false: 'Newest first',
              true: 'Oldest first',
            }, (value) => _edit(() => _oldestFirst = value ?? false)),
            _filter<String>(
              'Read state',
              _readState,
              const {
                'all': 'Any read state',
                'read': 'Read',
                'unread': 'Unread',
              },
              (value) => _edit(() => _readState = value ?? 'all'),
              enabled: incoming,
            ),
            _filter<String>(
              'Inbox organization',
              _organization,
              const {'all': 'Any', 'pinned': 'Pinned', 'archived': 'Archived'},
              (value) => _edit(() => _organization = value ?? 'all'),
              enabled: incoming,
            ),
          ],
        ),
        const SizedBox(height: 8),
        TextField(
          controller: _label,
          enabled: _editable && incoming,
          maxLength: 64,
          onChanged: (_) => _edit(() {}),
          decoration: InputDecoration(
            labelText: 'Label',
            hintText: 'Any label',
            counterText: '',
            suffixIcon: _labels.isEmpty
                ? null
                : PopupMenuButton<String>(
                    tooltip: 'Choose an existing label',
                    enabled: _editable && incoming,
                    onSelected: (value) => _edit(() => _label.text = value),
                    itemBuilder: (_) => [
                      const PopupMenuItem(value: '', child: Text('Any label')),
                      for (final label in _labels)
                        PopupMenuItem(value: label, child: Text(label)),
                    ],
                  ),
          ),
        ),
        const SizedBox(height: 8),
        const Text(
          'Read state, labels, pins, and archive apply to incoming messages.',
        ),
      ],
    );
  }

  Widget _matching(OwnerExportSearchResult result) {
    final count = result.matchCount;
    return Column(
      key: _resultsStart,
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        const OwnerHeading('Matching messages'),
        if (result.omittedOversized > 0)
          Text(
            result.omittedOversized == 1
                ? 'One message was too long to check and was skipped.'
                : '${result.omittedOversized} messages were too long to check and were skipped.',
          ),
        OwnerSmsResultSummary(count: count, paged: false),
        if (count == 0) const Text('No messages match these filters.'),
        if (count > 0) ...[
          Wrap(
            spacing: 8,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              if (!_allMatches || _selectionKeys.isNotEmpty)
                TextButton(
                  onPressed: _exporting
                      ? null
                      : () => _reviewSelection(() {
                          _allMatches = true;
                          _selectionKeys.clear();
                        }),
                  child: const Text('Select all matches'),
                ),
              if (_selectedCount > 0)
                TextButton(
                  onPressed: _exporting
                      ? null
                      : () => _reviewSelection(() {
                          _allMatches = false;
                          _selectionKeys.clear();
                        }),
                  child: const Text('Clear selection'),
                ),
              if (_selectedCount > 0)
                Semantics(
                  liveRegion: true,
                  child: Text('$_selectedCount selected'),
                ),
            ],
          ),
          for (final row in _pageRows) _message(row),
          if (count > _pageSize)
            OwnerSmsPagination(
              page: _page + 1,
              previous: _loadingPage || _exporting || _page == 0
                  ? null
                  : () => _changePage(_page - 1),
              next:
                  _loadingPage || _exporting || (_page + 1) * _pageSize >= count
                  ? null
                  : () => _changePage(_page + 1),
            ),
        ],
        const SizedBox(height: 12),
      ],
    );
  }

  Widget _message(OwnerExportRow row) {
    final incoming = row.direction == 'incoming';
    final address =
        row.address ?? (incoming ? 'Unknown sender' : 'Unknown recipient');
    final checked = _allMatches != _selectionKeys.contains(row.key);
    void toggle() => unawaited(
      _reviewSelection(() {
        if (!_selectionKeys.remove(row.key)) _selectionKeys.add(row.key);
      }),
    );
    return OwnerSmsCard(
      key: ValueKey(row.key),
      title: address,
      preview: row.body,
      timestamp: row.timestampMillis,
      slot: int.tryParse(row.simId ?? ''),
      unread: 0,
      details: incoming ? 'Incoming' : 'Outgoing',
      onTap: _exporting ? null : toggle,
      selection: Checkbox(
        value: checked,
        semanticLabel:
            '${checked ? 'Deselect' : 'Select'} message ${incoming ? 'from' : 'to'} $address',
        onChanged: _exporting ? null : (_) => toggle(),
      ),
    );
  }

  Widget _exportPanel() {
    final canExport = _preview != null && !_exporting;
    return OwnerPanel(
      children: [
        const OwnerHeading('Export preview'),
        Text(_selectionDescription()),
        SwitchListTile(
          contentPadding: EdgeInsets.zero,
          title: const Text('Include message text'),
          value: _includeText,
          onChanged: _exporting
              ? null
              : (value) => _reviewSelection(() => _includeText = value),
        ),
        if (_previewLoading) const LinearProgressIndicator(),
        if (_preview case final preview?) ...[
          _previewNotice(preview),
          if (preview.shownCount > 0) ...[
            TextButton.icon(
              onPressed: _exporting
                  ? null
                  : () => setState(() => _expandedPreview = true),
              icon: const Icon(Icons.fullscreen),
              label: const Text('Expand JSON preview'),
            ),
            SizedBox(
              height: (MediaQuery.sizeOf(context).height * .36)
                  .clamp(240, 360)
                  .toDouble(),
              child: _JsonPreview(preview.json),
            ),
          ],
        ],
        if (_copyTooLarge)
          Semantics(
            liveRegion: true,
            child: const Text(
              'This selection is too large for the clipboard. Save the full JSON file instead.',
            ),
          ),
        const SizedBox(height: 12),
        const Text(
          'After exporting, the clipboard or chosen file destination holds a copy.',
        ),
        const SizedBox(height: 8),
        Wrap(
          spacing: 8,
          runSpacing: 4,
          children: [
            FilledButton.icon(
              onPressed: canExport && !_copyTooLarge
                  ? () => _export(null)
                  : null,
              icon: const Icon(Icons.content_copy),
              label: const Text('Copy JSON'),
            ),
            for (final format in _formats.entries)
              OutlinedButton(
                onPressed: canExport ? () => _export(format.key) : null,
                child: Text(format.value),
              ),
          ],
        ),
      ],
    );
  }

  String _selectionDescription() {
    final count = _selectedCount;
    final selection = count == 1 ? '1 message' : '$count messages';
    return '$selection · ${_includeText ? 'With message text' : 'Metadata only'}';
  }

  Widget _previewNotice(OwnerExportPreview preview) {
    if (preview.shownCount == 0) {
      return const Text(
        'The first message is too large to preview. The file will include the full selection.',
      );
    }
    return preview.shownCount < _selectedCount
        ? Text(
            'Previewing ${preview.shownCount} of $_selectedCount selected messages. The file will include them all.',
          )
        : const SizedBox.shrink();
  }

  Widget _expandedJson(OwnerExportPreview preview) => OwnerContentWidth(
    child: Padding(
      padding: const EdgeInsets.fromLTRB(20, 12, 20, 16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(_selectionDescription()),
          _previewNotice(preview),
          const SizedBox(height: 12),
          Expanded(child: _JsonPreview(preview.json)),
        ],
      ),
    ),
  );
}

class _JsonPreview extends StatelessWidget {
  const _JsonPreview(this.json);

  final String json;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final lines = json.split('\n');
    return DecoratedBox(
      decoration: BoxDecoration(
        color: theme.colorScheme.surfaceContainerHighest,
        borderRadius: BorderRadius.circular(12),
      ),
      child: ListView.builder(
        key: const PageStorageKey('owner-export-json-lines'),
        primary: false,
        padding: const EdgeInsets.all(12),
        semanticChildCount: lines.length,
        itemCount: lines.length,
        itemBuilder: (context, index) => Text(
          lines[index],
          style: theme.textTheme.bodySmall?.copyWith(fontFamily: 'monospace'),
        ),
      ),
    );
  }
}
