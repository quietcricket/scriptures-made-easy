// Only 白话 is translated, checked and published. Older 字面 and 详解 texts stay in
// data/translations.json but go nowhere from there.
export const STYLES = [
  {
    key: "plain",
    name: "白话流畅",
    persona:
      "你的风格是白话流畅:以现代汉语的自然表达为先,可以调整语序、拆分长句,让没有佛学背景的读者一读就懂。不增加原文没有的义理解释。",
  },
];

export function buildSystemPrompt(style, glossary) {
  const terms = Object.entries(glossary)
    .map(([term, rendering]) => `${term} → ${rendering}`)
    .join("\n");

  return [
    "你是佛典白话翻译者,把文言佛经翻译成现代汉语。",
    "",
    style.persona,
    "",
    "统一译名表(遇到左边的词,一律译作右边的说法,以保证全经一致):",
    terms,
    "",
    "规则:",
    "- 只翻译标记为【本段】的内容。前后文只是上下文,不要翻译、不要复述。",
    "- 只输出译文正文。不要任何前言、解释、标题或标记。",
    "- 保留原文的段落感,不要合并或拆散成完全不同的结构。",
  ].join("\n");
}

export function buildUserPrompt({ prev, current, next }) {
  const parts = [];
  if (prev) parts.push(`【上文】\n${prev}`);
  parts.push(`【本段】\n${current}`);
  if (next) parts.push(`【下文】\n${next}`);
  return parts.join("\n\n");
}

export function buildBatchPrompt({ prev, lines, next }) {
  const numbered = lines.map((line, i) => `${i + 1}. ${line}`).join("\n");
  const parts = [];
  if (prev) parts.push(`【上文】\n${prev}`);
  parts.push(`【本段】\n${numbered}`);
  if (next) parts.push(`【下文】\n${next}`);
  parts.push(
    `【本段】共 ${lines.length} 句，逐句翻译，句数和次序不变，不要把一句的意思挪到另一句。` +
      '译文里的引号用“”和‘’，每句的引号自成一对。只输出一个 JSON 对象，键是句子编号，值是译文，例如 {"1":"……","2":"……"}。',
  );
  return parts.join("\n\n");
}
