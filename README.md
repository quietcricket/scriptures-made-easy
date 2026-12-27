# 佛典白话

[English](README.en.md)

一句原文，一句白话，自己读懂佛经。

<img src="docs/images/reader.png" width="270" alt="《楞严经》对读页面：原文在上，白话在下">

## 为什么做这个

佛经很难懂，很多译成现代汉语的版本读起来仍然吃力。网上讲经的视频很多，但听别人讲，和自己一句一句读，是两回事。

这个项目想让没有佛学基础的人也能自己读：把经文拆成一句一句，原文和白话放在一起，生词点一下就有解释。

## 现在有什么

一个 Android 应用，不用注册，装好就能离线读。可以对读、只看白话或只看原文，读到哪里会自动记住。

| 经文 | 原文出处 | 句数 |
| --- | --- | --- |
| 心经 | T08n0251 | 16 |
| 金刚经 | T08n0235 | 194 |
| 阿弥陀经 | T12n0366 | 56 |
| 普门品 | T09n0262 | 71 |
| 八大人觉经 | T17n0779 | 13 |
| 楞严经 | T19n0945 | 2048 |

**目前的白话由人工智能生成，还没有经过专家审校，可能有错。** 所以很需要懂佛经、懂文言，或者只是认真读的人来帮忙。

## 一起来翻译

不会写程序也能参与。最有用的是：

- **指出看不懂的地方。** 如果读完白话还是不明白，那就是译文的问题。
- **改正错误**：意思译错、说话人弄错、漏译、读音不对。
- **重写一句或一段**，换成您自己的译文。
- **添加一部新经。**

不熟悉代码的话，开一个 Issue，写明经名、第几句、原文和您建议的译文即可。

### 怎样算好的译文

- 没读过佛经的人，读一遍就能懂。
- 忠于原文，不加入原文没有的道理。需要解释的词，写进词语注释。
- 说清楚是谁在说话。
- 同一个词前后译法一致，先查 `glossary.json`。
- 注家有不同说法时，请在提交说明里写出您依据的是哪一种。
- 请提交自己的译文，不要抄录他人已出版的译本。

### 直接修改

内容都在 `tools/pipeline/data/`：

| 文件 | 内容 |
| --- | --- |
| `raw/<经名>.txt` | 原文，一行一句 |
| `translations.json` | 白话译文 |
| `terms.json` | 点词注释：读音、意思、说明 |
| `glossary.json` | 统一译名；`glossary.<经名>.json` 只用于那一部经 |
| `sutras.json` | 经名、简介、分段 |

改一句译文：

1. 在 `translations.json` 里找到那一句。编号从 0 开始，应用里的“第 9 句”就是 `xinjing-0008::plain`。只有以 `::plain` 结尾的会显示在应用里。
2. 修改 `text`，把 `model` 改成 `"human"`。重新运行机器翻译不会覆盖已有的译文。
3. 在 `sutras.json` 里把这部经的 `content_version` 加 1，已安装的应用才会更新。
4. 运行检查并生成应用内容，然后向 `dev` 分支提交 Pull Request：

```bash
npm install
npm run qa        # 列出漏译和没有按统一译名翻译的地方，有些只是提醒
npm run publish   # 写入 Android 应用自带的经文
npm test
```

### 添加一部新经

先开一个 Issue 说一声，免得重复。然后：

1. 把原文放进 `raw/<经名>.txt`，一行一句，写明来源。
2. 在 `sutras.json` 里加一项，照已有的经填写。`sections` 的编号是每段第一句的编号，从 0 开始。
3. 运行 `npm run chunk` 生成句子编号。
4. 自己把译文写进 `translations.json`，或运行 `npm run translate <经名>` 先得到机器初稿再逐句修改。机器翻译需要安装 [Codex CLI](https://github.com/openai/codex) 并登录，会占用您自己的额度。
5. 在应用的“关于”页（`AboutScreen.kt`）注明原文出处，把 `ReaderFlowTest.kt` 里的 `SUTRAS` 加 1，再按上面第 4 步检查并提交。

已有的经文请不要增删或拆分原文的行：编号按行计算，改动会让后面的译文全部错位。

## 开发

需要 Node.js 20 以上、JDK 17 和 Android SDK 35。应用支持 Android 8.0（API 26）以上。

用 Android Studio 打开 `android/` 目录运行，或者：

```bash
cd android
./gradlew installDebug        # 安装到已连接的设备或模拟器
./gradlew testDebugUnitTest
```

- `android/`：应用，Kotlin 和 Jetpack Compose
- `tools/pipeline/`：把原文和译文整理成应用读取的 JSON
- `docs/superpowers/specs/`：设计说明

iOS 版本以后再做，会使用同一份 JSON 内容。

## 来源与授权

原文取自 [CBETA](https://www.cbeta.org) 电子佛典，底本为《大正新脩大藏经》，已转为简体字并调整标点和分句。CBETA 资料采用“创用 CC 姓名标示－非商业性－相同方式分享 3.0 台湾”授权，仅限非营利使用。

本项目的代码采用 [MIT](LICENSE) 授权。白话译文、词语注释、译名表和分段采用 [CC BY-NC-SA 4.0](LICENSE-CONTENT.md) 授权：注明出处、不作商业用途、以相同方式分享。提交译文即表示您同意以此方式授权。
