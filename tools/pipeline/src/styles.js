export const STYLES = [
  {
    key: "literal",
    name: "直译严谨",
    persona:
      "你的风格是直译严谨:紧贴原文语序与结构,尽量一一对应,不增补原文没有的内容,只在现代汉语无法直接对应时才作最小改写。",
  },
  {
    key: "plain",
    name: "白话流畅",
    persona:
      "你的风格是白话流畅:以现代汉语的自然表达为先,可以调整语序、拆分长句,让没有佛学背景的读者一读就懂。不增加原文没有的义理解释。",
  },
  {
    key: "gloss",
    name: "解释加注",
    persona:
      "你的风格是解释加注:在流畅白话的基础上,对专有名词、典故、隐含前提用括号作简短说明。注解要短,每处不超过十五字,不要展开长篇义理。",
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
