const component = String.raw`(?:\p{Emoji_Modifier_Base}\uFE0F?\p{Emoji_Modifier}|\p{Emoji}\uFE0F|(?!\p{Regional_Indicator}|\p{Emoji_Modifier})\p{Emoji_Presentation})`;
const emoji = String.raw`(?:\p{Regional_Indicator}{2}|[#*0-9]\uFE0F?\u20E3|🏴[\u{E0061}-\u{E007A}]+\u{E007F}|${component}(?:\u200D${component})*)`;
const emojiOnly = new RegExp(String.raw`^(?:${emoji}\s*)+$`, "u");

export function isEmojiOnly(text) {
  return emojiOnly.test(text?.trim() || "");
}
