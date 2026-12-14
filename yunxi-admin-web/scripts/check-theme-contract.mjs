// 主题静态契约：防止组件库升级后自定义选择器零匹配，或变量被改名。
// 零依赖，直接读取本地已安装的 element-plus 样式表做对照。

import { readFileSync } from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const webRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const themePath = process.env.THEME_CSS_PATH
  ? path.resolve(process.env.THEME_CSS_PATH)
  : path.join(webRoot, 'src/styles/theme.css')
const theme = readFileSync(themePath, 'utf8')
const elementPlus = readFileSync(path.join(webRoot, 'node_modules/element-plus/dist/index.css'), 'utf8')
const failures = []

const stripComments = (css) => css.replace(/\/\*[\s\S]*?\*\//g, '')
const themeCss = stripComments(theme)
const epCss = stripComments(elementPlus)

// 组件库里必须真实存在、且本主题确实依赖的类名组合。
const requiredPairs = [
  ['el-select__wrapper', 'is-focused'],
  ['el-input__wrapper', 'is-focus'],
  ['el-button', 'is-disabled'],
  ['el-button--primary'],
  ['el-tag--plain', 'el-tag--success'],
  ['el-tag--dark'],
  ['el-menu-item-group__title'],
  ['el-table'],
  ['el-table__row--striped'],
  ['el-descriptions__label', 'is-bordered-label'],
  ['el-dialog__title'],
  ['el-pagination', 'is-background', 'is-active'],
  ['el-empty__description'],
  ['el-form-item__label'],
  ['el-card'],
  ['el-alert'],
]

// 主题自身必须保留的修复契约（这些形状一旦被改坏，浏览器里会回归）。
const requiredThemePatterns = [
  { pattern: /not\(\[class\*="el-button--"\]\)/, why: '默认按钮必须按「无类型修饰类」命中，不能写 el-button--default' },
  { pattern: /not\(:disabled\):not\(\.is-disabled\)/, why: '禁用/加载态主按钮不得再被渐变覆盖' },
  { pattern: /\.el-tag:not\(\.el-tag--plain\):not\(\.el-tag--dark\)/, why: '标签状态色必须走变量，保住 effect="plain" 语义' },
  { pattern: /\.filters > \* \{ flex: 1 1 240px/, why: '筛选条弹性列是页面骨架的一部分' },
]

// 已知会造成真实 bug 的形状，出现即失败。
const forbiddenThemePatterns = [
  { pattern: /\.el-button--default:not\(/, why: '默认按钮没有 el-button--default 类，该选择器零匹配' },
  { pattern: /animation:\s*yunxi-page-enter/, why: '页面入场动画的 transform 会成为 fixed 弹窗遮罩的包含块' },
]

const rulePreludes = [...epCss.matchAll(/([^{}]+)\{/g)].map((match) => match[1])
const tokensOf = (selector) => [...selector.matchAll(/\.([A-Za-z_][\w-]*)/g)].map((match) => match[1])

for (const pair of requiredPairs) {
  const found = rulePreludes.some((prelude) => {
    const tokens = new Set(tokensOf(prelude))
    return pair.every((token) => tokens.has(token))
  })
  if (!found) failures.push(`组件库 CSS 中找不到类组合: ${pair.join(' + ')}`)
}

// 主题里写的每个 el-* 类，组件库 CSS 里必须出现同名类。
const themeTokens = new Set()
for (const prelude of [...themeCss.matchAll(/([^{}]+)\{/g)].map((match) => match[1])) {
  if (!prelude.includes('.el-')) continue
  for (const token of tokensOf(prelude)) themeTokens.add(token)
}
for (const token of themeTokens) {
  if (!token.startsWith('el-')) continue
  if (!new RegExp(`\\.${token}\\b`).test(epCss)) failures.push(`主题选择器零匹配: .${token} 不在 element-plus/dist/index.css`)
}

// 变量消费必须有定义来源（主题自身或组件库）。
const usedVars = new Set([...themeCss.matchAll(/var\((--el-[\w-]+)/g)].map((match) => match[1]))
const definedVars = new Set([
  ...[...themeCss.matchAll(/(--el-[\w-]+)\s*:/g)].map((match) => match[1]),
  ...[...epCss.matchAll(/(--el-[\w-]+)\s*:/g)].map((match) => match[1]),
])
for (const variable of usedVars) {
  if (!definedVars.has(variable)) failures.push(`变量未定义: ${variable}`)
}

for (const { pattern, why } of requiredThemePatterns) {
  if (!pattern.test(themeCss)) failures.push(`主题缺少契约形状: ${why}`)
}
for (const { pattern, why } of forbiddenThemePatterns) {
  if (pattern.test(themeCss)) failures.push(`主题出现禁止形状: ${why}`)
}

if (failures.length) {
  console.error(`主题契约 FAIL (${failures.length}):`)
  failures.forEach((item) => console.error(`  - ${item}`))
  process.exit(1)
}
console.log(
  `主题契约 PASS: ${requiredPairs.length} 组组件类组合命中, ${themeTokens.size} 个 el-* 类命中, ` +
    `${usedVars.size} 个 el-* 变量有定义, ${requiredThemePatterns.length} 条主题形状断言通过。`,
)
