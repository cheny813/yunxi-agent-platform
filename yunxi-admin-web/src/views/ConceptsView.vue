<script setup lang="ts">
/** 概念导览：用两张关系图说明平台核心概念的归属与计费链路。 */
const misconceptions = [
  { myth: '租户就是客户单位 / 第三方应用', fact: '租户是资源、配额、价目与账单的最外层边界；第三方应用是注册在租户名下的接入方，两者不是同一个东西。' },
  { myth: '机构是更小的租户', fact: '机构是租户内的身份 scope，可成层级（养老机构、助餐点只是性质标签，仅示例）；机构不拥有独立的应用、价目或账单。' },
  { myth: '机构性质决定智能体行为', fact: 'nature（养老机构 / 助餐点等）只是机构目录里的展示分组元数据，框架与运行时不读取它；不同性质的机构在智能体框架眼里完全一样。' },
  { myth: '机构有自己的独立配额', fact: '配额分租户、机构、用户三级；机构桶按 tenant + org 聚合该机构下所有用户，不含祖先、不含 userId。' },
  { myth: 'Redis 计数就是账单', fact: 'Redis 计数 24 小时过期，只用于限流判定。用量账本 append-only 落库才是计费唯一真相源。' },
  { myth: '应用决定了用哪个模型', fact: '应用是调用入口与凭证载体；实际模型由租户模型绑定与路由默认值解析，价目按「模型 × token 类别」计价，应用不参与计价。' },
]

const navigation = [
  { question: '有哪些租户、各自叫什么', page: '租户管理', detail: '租户注册表是租户 ID 与名称的唯一真相源。' },
  { question: '有哪些应用、怎么拿凭证', page: '应用管理', detail: '应用注册在租户名下，凭证在此维护。' },
  { question: '机构层级与权威显示名在哪维护', page: '机构目录', detail: '维护机构树、性质标签与权威显示名，覆盖第三方自报名。' },
  { question: '机构、用户怎么限额', page: '配额管理', detail: '按租户 / 机构 / 用户三级配置，未配置即不限额。' },
  { question: '这段时间用了多少 token', page: '用量对账', detail: '按账期与 scope 查询账本行，核对归因与 token 合计。' },
  { question: '单价是多少、改过几次', page: '价目管理', detail: '按 INPUT / OUTPUT 查看版本化单价与生效区间。' },
  { question: '这个账期要结多少', page: '金额账单', detail: '按账期生成不可变账单，逐行对账并查看未计价标记。' },
]
</script>

<template>
  <div class="page">
    <div class="page-head">
      <h2>概念关系图</h2>
    </div>

    <p class="hint">
      租户、应用、机构、用户是最容易混淆的一组概念。一句话先记住：
      <strong>租户是资源与计费的边界；应用注册在租户名下；机构是租户内的身份 scope，可成层级，最终挂用户。</strong>
      toC 产品没有机构层，用户直接挂在租户下。下面两张图分别说明「谁属于谁」与「一次调用如何变成账单」。
    </p>

    <h3 class="section-title">一、身份与归属</h3>
    <div class="diagram-card">
      <svg viewBox="0 0 920 356" role="img" aria-label="租户、应用、机构层级与用户的归属关系图">
        <path class="edge" d="M460 78 V104 M300 104 H660 M300 104 V132 M660 104 V132" />
        <text class="edge-label" x="500" y="99">拥有</text>

        <rect class="box box-tenant" x="350" y="14" width="220" height="64" rx="10" />
        <text class="title" x="460" y="38">租户 Tenant</text>
        <text class="sub" x="460" y="57">资源与计量的最外层边界</text>
        <text class="note" x="460" y="72">不是第三方应用</text>

        <rect class="box box-scope" x="190" y="132" width="220" height="76" rx="10" />
        <text class="title" x="300" y="156">应用 Application</text>
        <text class="sub" x="300" y="176">注册在租户名下，调用入口</text>
        <text class="note" x="300" y="193">第三方应用只是接入方</text>

        <rect class="box box-scope" x="510" y="132" width="300" height="76" rx="10" />
        <text class="title" x="660" y="156">机构 Org（单一 orgId，可成层级）</text>
        <text class="sub" x="660" y="176">养老机构 / 助餐点等只是 nature 标签（示例）</text>
        <text class="note" x="660" y="193">性质不影响智能体框架行为</text>

        <path class="edge" d="M300 208 V234 H660 M660 208 V258" />
        <text class="edge-label" x="470" y="229">最终挂用户</text>

        <rect class="box box-user" x="510" y="258" width="300" height="64" rx="10" />
        <text class="title" x="660" y="282">用户 User</text>
        <text class="sub" x="660" y="301">toC 无机构时用户直接挂租户</text>
      </svg>
      <p class="legend">
        机构是租户内唯一的机构维度（单一 orgId），按 parentOrgId 成树，叶子下挂用户；不同机构性质只是展示标签，框架一视同仁。
      </p>
    </div>

    <h3 class="section-title">二、一次调用如何变成账单</h3>
    <div class="diagram-card">
      <svg viewBox="0 0 920 152" role="img" aria-label="从调用请求到金额账单的计费链路">
        <defs>
          <marker id="concept-arrow" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6" markerHeight="6" orient="auto">
            <path d="M0 0 L10 5 L0 10 z" class="arrow-head" />
          </marker>
        </defs>
        <path class="edge" d="M160 52 H196" marker-end="url(#concept-arrow)" />
        <path class="edge" d="M350 52 H386" marker-end="url(#concept-arrow)" />
        <path class="edge" d="M540 52 H576" marker-end="url(#concept-arrow)" />
        <path class="edge" d="M730 52 H766" marker-end="url(#concept-arrow)" />

        <rect class="box box-flow" x="10" y="16" width="150" height="72" rx="10" />
        <text class="title" x="85" y="42">调用请求</text>
        <text class="sub" x="85" y="62">tenant / org / user</text>
        <text class="note" x="85" y="78">身份由验签 claim 决定</text>

        <rect class="box box-flow" x="200" y="16" width="150" height="72" rx="10" />
        <text class="title" x="275" y="42">配额判定</text>
        <text class="sub" x="275" y="62">租户 / 机构 / 用户桶</text>
        <text class="note" x="275" y="78">最严格的桶先生效</text>

        <rect class="box box-accent" x="390" y="16" width="150" height="72" rx="10" />
        <text class="title" x="465" y="42">用量账本</text>
        <text class="sub" x="465" y="62">每次调用 append 一行</text>
        <text class="note" x="465" y="78">计费唯一真相源</text>

        <rect class="box box-flow" x="580" y="16" width="150" height="72" rx="10" />
        <text class="title" x="655" y="42">价目表</text>
        <text class="sub" x="655" y="62">模型 × INPUT / OUTPUT</text>
        <text class="note" x="655" y="78">版本化生效区间</text>

        <rect class="box box-accent" x="770" y="16" width="140" height="72" rx="10" />
        <text class="title" x="840" y="42">金额账单</text>
        <text class="sub" x="840" y="62">账期 [起, 止) 快照</text>
        <text class="note" x="840" y="78">不可变、可逐行对账</text>
      </svg>
      <p class="legend">
        机构配额是「该机构下所有用户之和」的上限，桶键为 <code>tenant + org</code>（叶子机构），不含祖先机构、不含 userId；
        Redis 配额计数 24 小时过期，仅用于限流，不作计费依据。
      </p>
    </div>

    <h3 class="section-title">三、常见误解</h3>
    <el-table :data="misconceptions" stripe class="explain-table">
      <el-table-column prop="myth" label="常见理解" min-width="260" />
      <el-table-column prop="fact" label="实际口径" min-width="460" />
    </el-table>

    <h3 class="section-title">四、想看什么，去哪个页面</h3>
    <el-table :data="navigation" stripe class="explain-table">
      <el-table-column prop="question" label="我想知道" min-width="260" />
      <el-table-column prop="page" label="对应页面" min-width="200" />
      <el-table-column prop="detail" label="能看到什么" min-width="360" />
    </el-table>
  </div>
</template>

<style scoped>
.diagram-card {
  padding: 16px 18px 12px;
  margin-bottom: 18px;
  border: 1px solid var(--yunxi-line);
  border-radius: var(--yunxi-radius);
  background: var(--yunxi-surface-2);
  overflow-x: auto;
}
.diagram-card svg { display: block; width: 100%; min-width: 760px; height: auto; }
.hint,
.legend {
  word-break: keep-all;
  line-break: strict;
}
.legend {
  margin: 8px 0 0;
  color: var(--yunxi-ink-2);
  font-size: 12.5px;
  line-height: 1.7;
}
.legend code {
  padding: 1px 5px;
  border-radius: 4px;
  background: var(--yunxi-accent-soft);
  color: var(--yunxi-accent-dark);
}
.box { stroke-width: 1.5; }
.box-tenant { fill: var(--yunxi-accent-soft); stroke: var(--yunxi-accent); }
.box-scope { fill: var(--yunxi-surface); stroke: var(--yunxi-line-strong); }
.box-user { fill: #eaf7f1; stroke: var(--yunxi-mint); }
.box-flow { fill: var(--yunxi-surface); stroke: var(--yunxi-line-strong); }
.box-accent { fill: var(--yunxi-accent-soft); stroke: var(--yunxi-accent); }
.edge { fill: none; stroke: var(--yunxi-line-strong); stroke-width: 1.6; }
.arrow-head { fill: var(--yunxi-line-strong); }
.edge-label { fill: var(--yunxi-muted); font-size: 10px; }
.title { fill: var(--yunxi-ink); font-size: 14px; font-weight: 700; text-anchor: middle; }
.sub { fill: var(--yunxi-ink-2); font-size: 11px; text-anchor: middle; }
.note { fill: var(--yunxi-muted); font-size: 10px; text-anchor: middle; }
.explain-table { margin-bottom: 18px; }
</style>
