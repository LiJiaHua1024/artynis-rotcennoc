# 样例适配：拉弓格挡（代码型）

目标是判分器自带的 Fabric 样例模组 `verifier/compat-fixtures/bow-guard`：让 `BowItem#getUseAnimation` 返回 `BLOCK`，拉开的弓能格挡。
Forge 改过的 `LivingEntity#isBlocking` 只认 `ItemStack#canPerformAction(SHIELD_BLOCK)`，模组的 mixin 不报错，也不再生效。

数据规则只能让 `isBlocking` 整个回到原版，那会丢掉 Forge 的工具动作判定。这里用类转换器在 `canPerformAction` 后面补一个
`|| getUseAnimation() == BLOCK`，两边的行为都保住。

自测和演练用（`fixture` 来源），合并到 `main` 的 PR 只接受 Modrinth 来源。格式见 `verifier/compat-judge/FORMAT.md`。
