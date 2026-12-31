import 'package:flutter/gestures.dart';
import 'package:material_ui/material_ui.dart';

enum OwnerMessagePartKind { phone, link, code, reference }

class OwnerMessagePart {
  const OwnerMessagePart(this.kind, this.start, this.value);

  final OwnerMessagePartKind kind;
  final int start;
  final String value;

  int get end => start + value.length;
}

final _link = RegExp(
  r'(?<![\w])https?://[^\s<>"\u0000-\u001f]+',
  caseSensitive: false,
);
final _bidiControls = RegExp(r'[\u202a-\u202e\u2066-\u2069]');
const _codeLabel =
    r'verification (?:code|PIN)|authentication code|security code|'
    r'one[- ]time (?:code|password)|OTP|passcode|PIN(?: code)?';
final _code = RegExp(
  '\\b(?:$_codeLabel)\\b'
  r'(?:[ \t]*[=:][ \t]*|[ \t]+(?:is[ \t]+)?)([A-Z0-9]{4,12})(?![A-Z0-9])',
  caseSensitive: false,
);
final _codeBeforeLabel = RegExp(
  r'(?<![A-Z0-9])([A-Z0-9]{4,12})[ \t]+is[ \t]+your[ \t]+'
  '(?:$_codeLabel)\\b',
  caseSensitive: false,
);
final _reference = RegExp(
  r'\b(?:reference(?: (?:number|ID))?|ref|transaction (?:ID|reference)|receipt (?:number|ID)|'
  r'tracking (?:number|ID)|order (?:number|ID))[ \t]*(?:[:=#][ \t]*|is[ \t]+|[ \t]+)'
  r'([A-Z0-9][A-Z0-9_/-]{3,35})(?![A-Z0-9_/-])',
  caseSensitive: false,
);
final _phone = RegExp(r'(?<![\w+])\+?[0-9][0-9 .()\-]{6,24}[0-9](?![\w+])');
final _formattedNanp = RegExp(
  r'(?<![\w+(])(?:\([2-9][0-9]{2}\)[ ]*|[2-9][0-9]{2}[. -])'
  r'[2-9][0-9]{2}[. -][0-9]{4}(?![\w+])',
);
final _digits = RegExp(r'[0-9]');
final _localMobile = RegExp(r'^0[79][0-9]{8}$');
final _internationalMobile = RegExp(r'^\+[1-9][0-9]{7,14}$');
final _closingPunctuation = RegExp(r'[).,;!?\]]+$');

List<OwnerMessagePart> identifyOwnerMessageParts(String body) {
  const maxParts = 32;
  const maxBodyLength = 16384;
  if (body.length > maxBodyLength) return const [];

  final parts = <OwnerMessagePart>[];
  void add(OwnerMessagePartKind kind, int start, String value) {
    final end = start + value.length;
    if (parts.any((part) => start < part.end && end > part.start)) return;
    parts.add(OwnerMessagePart(kind, start, value));
  }

  for (final match in _link.allMatches(body)) {
    if (parts.length == maxParts) break;
    final value = match.group(0)!.replaceFirst(_closingPunctuation, '');
    if (value.length > 2048 || _bidiControls.hasMatch(value)) continue;
    final uri = Uri.tryParse(value);
    if (uri == null || uri.host.isEmpty || uri.userInfo.isNotEmpty) continue;
    add(OwnerMessagePartKind.link, match.start, value);
  }
  for (final match in _code.allMatches(body)) {
    if (parts.length == maxParts) break;
    final value = match.group(1)!;
    if (!_digits.hasMatch(value)) continue;
    add(OwnerMessagePartKind.code, match.end - value.length, value);
  }
  for (final match in _codeBeforeLabel.allMatches(body)) {
    if (parts.length == maxParts) break;
    final value = match.group(1)!;
    if (!_digits.hasMatch(value)) continue;
    add(OwnerMessagePartKind.code, match.start, value);
  }
  for (final match in _reference.allMatches(body)) {
    if (parts.length == maxParts) break;
    final value = match.group(1)!;
    if (!_digits.hasMatch(value)) continue;
    add(OwnerMessagePartKind.reference, match.end - value.length, value);
  }
  for (final match in _phone.allMatches(body)) {
    if (parts.length == maxParts) break;
    final value = match.group(0)!;
    final digits = _digits.allMatches(value).map((m) => m.group(0)!).join();
    if (value.startsWith('+')
        ? !_internationalMobile.hasMatch('+$digits')
        : !_localMobile.hasMatch(digits)) {
      continue;
    }
    add(OwnerMessagePartKind.phone, match.start, value);
  }
  for (final match in _formattedNanp.allMatches(body)) {
    if (parts.length == maxParts) break;
    add(OwnerMessagePartKind.phone, match.start, match.group(0)!);
  }
  return parts..sort((a, b) => a.start.compareTo(b.start));
}

class OwnerMessageText extends StatefulWidget {
  const OwnerMessageText({
    required this.body,
    required this.onPartTap,
    required this.onCopy,
    super.key,
  });

  final String body;
  final ValueChanged<OwnerMessagePart> onPartTap;
  final ValueChanged<String> onCopy;

  @override
  State<OwnerMessageText> createState() => _OwnerMessageTextState();
}

class _OwnerMessageTextState extends State<OwnerMessageText> {
  final _gestures = <TapGestureRecognizer>[];
  List<OwnerMessagePart> _parts = const [];
  TextSelection? _selection;

  @override
  void initState() {
    super.initState();
    _identifyParts();
  }

  @override
  void didUpdateWidget(OwnerMessageText oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.body != widget.body) _identifyParts();
  }

  void _identifyParts() {
    _disposeGestures();
    _selection = null;
    _parts = identifyOwnerMessageParts(widget.body);
    for (final part in _parts) {
      _gestures.add(
        TapGestureRecognizer()..onTap = () => widget.onPartTap(part),
      );
    }
  }

  void _copySelection(TextSelection? selection) {
    if (selection == null ||
        !selection.isValid ||
        selection.isCollapsed ||
        selection.end > widget.body.length) {
      return;
    }
    widget.onCopy(selection.textInside(widget.body));
  }

  void _disposeGestures() {
    for (final gesture in _gestures) {
      gesture.dispose();
    }
    _gestures.clear();
  }

  @override
  void dispose() {
    _disposeGestures();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final spans = <TextSpan>[];
    final actionStyle = TextStyle(
      decoration: TextDecoration.underline,
      color: Theme.of(context).colorScheme.onSurface,
    );
    var offset = 0;
    for (var index = 0; index < _parts.length; index++) {
      final part = _parts[index];
      if (offset < part.start) {
        spans.add(TextSpan(text: widget.body.substring(offset, part.start)));
      }
      spans.add(
        TextSpan(
          text: part.value,
          style: actionStyle,
          recognizer: _gestures[index],
        ),
      );
      offset = part.end;
    }
    if (offset < widget.body.length) {
      spans.add(TextSpan(text: widget.body.substring(offset)));
    }
    return Actions(
      actions: {
        CopySelectionTextIntent: CallbackAction<CopySelectionTextIntent>(
          onInvoke: (_) {
            _copySelection(_selection);
            return null;
          },
        ),
      },
      child: SelectableText.rich(
        TextSpan(children: spans),
        onSelectionChanged: (selection, _) => _selection = selection,
        contextMenuBuilder: (context, editable) =>
            AdaptiveTextSelectionToolbar.buttonItems(
              anchors: editable.contextMenuAnchors,
              buttonItems: [
                for (final item in editable.contextMenuButtonItems)
                  if (item.type == ContextMenuButtonType.copy)
                    ContextMenuButtonItem(
                      type: ContextMenuButtonType.copy,
                      onPressed: () {
                        _copySelection(
                          editable.currentTextEditingValue.selection,
                        );
                        editable.hideToolbar();
                      },
                    )
                  else
                    item,
              ],
            ),
      ),
    );
  }
}
