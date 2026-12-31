import 'package:material_ui/material_ui.dart';

const _emojiChoices = [
  ('😀', 'Smile'),
  ('😂', 'Laugh'),
  ('😊', 'Happy'),
  ('😍', 'Heart eyes'),
  ('😎', 'Sunglasses'),
  ('🤔', 'Thinking'),
  ('😮', 'Surprised'),
  ('😢', 'Sad'),
  ('👍', 'Thumbs up'),
  ('👎', 'Thumbs down'),
  ('👏', 'Clap'),
  ('🙌', 'Hands up'),
  ('🙏', 'Thank you'),
  ('👋', 'Wave'),
  ('❤️', 'Heart'),
  ('🔥', 'Fire'),
  ('🎉', 'Celebrate'),
  ('✨', 'Sparkles'),
  ('✅', 'Check'),
  ('💯', 'One hundred'),
];

class _EmojiChoices extends StatelessWidget {
  const _EmojiChoices();

  @override
  Widget build(BuildContext context) => Wrap(
    spacing: 4,
    runSpacing: 4,
    children: [
      for (final (emoji, label) in _emojiChoices)
        IconButton(
          tooltip: label,
          onPressed: () => Navigator.pop(context, emoji),
          icon: Text(emoji, style: const TextStyle(fontSize: 25)),
        ),
    ],
  );
}

Future<String?> showOwnerEmojiPicker(BuildContext context) {
  return showModalBottomSheet<String>(
    context: context,
    showDragHandle: true,
    builder: (sheetContext) => SafeArea(
      child: Padding(
        padding: const EdgeInsets.fromLTRB(16, 0, 16, 16),
        child: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text('Emoji', style: Theme.of(sheetContext).textTheme.titleLarge),
              const SizedBox(height: 8),
              const _EmojiChoices(),
            ],
          ),
        ),
      ),
    ),
  );
}
