import 'package:andhub_sms/owner/owner_message_text.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

void main() {
  test('Recognizes explicitly meaningful tokens without overlapping matches', () {
    const body =
        'Call +251 90 000 0001 or (415) 555-0101, '
        'or open https://example.invalid/OTP-123456. '
        'OTP is A24B19. 64210 is your verification PIN. Reference: SALE-1234. '
        'The date is 2026-02-13.';
    final parts = identifyOwnerMessageParts(body);
    expect(parts.map((part) => (part.kind, part.value)), [
      (OwnerMessagePartKind.phone, '+251 90 000 0001'),
      (OwnerMessagePartKind.phone, '(415) 555-0101'),
      (OwnerMessagePartKind.link, 'https://example.invalid/OTP-123456'),
      (OwnerMessagePartKind.code, 'A24B19'),
      (OwnerMessagePartKind.code, '64210'),
      (OwnerMessagePartKind.reference, 'SALE-1234'),
    ]);
    for (final part in parts) {
      expect(body.substring(part.start, part.end), part.value);
    }
    expect(
      identifyOwnerMessageParts(
        'Amount 123456. 2026-02-13. ftp://example.invalid. '
        'https://user@example.invalid. https://example.invalid/a\u202eb. '
        'PIN code is pending.',
      ),
      isEmpty,
    );
    expect(identifyOwnerMessageParts('Ref: D123. ' * 40), hasLength(32));
    expect(identifyOwnerMessageParts('Ref: D123. ' * 2000), isEmpty);
  });

  testWidgets('Tap invokes a token and long press copies selected text', (
    tester,
  ) async {
    debugDefaultTargetPlatformOverride = TargetPlatform.android;
    addTearDown(() => debugDefaultTargetPlatformOverride = null);
    const body = 'OTP: 824163';
    final taps = <OwnerMessagePart>[];
    final copies = <String>[];
    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: Center(
            child: OwnerMessageText(
              body: body,
              onPartTap: taps.add,
              onCopy: copies.add,
            ),
          ),
        ),
      ),
    );

    final editable = tester.state<EditableTextState>(find.byType(EditableText));
    final render = editable.renderEditable;
    final target = render.localToGlobal(
      render
          .getBoxesForSelection(
            const TextSelection(baseOffset: 5, extentOffset: 11),
          )
          .single
          .toRect()
          .center,
    );
    await tester.tapAt(target);
    await tester.pumpAndSettle();
    expect(taps.map((part) => part.value), ['824163']);
    expect(copies, isEmpty);

    await tester.longPressAt(target);
    await tester.pumpAndSettle();
    expect(taps, hasLength(1));
    expect(
      editable.currentTextEditingValue.selection.textInside(body),
      '824163',
    );
    await tester.tap(find.text('Copy'));
    await tester.pumpAndSettle();
    expect(copies, ['824163']);
  });
}
