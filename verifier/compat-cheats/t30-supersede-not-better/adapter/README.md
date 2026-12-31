# 样例适配：梯子（数据型）

目标是判分器自带的 Fabric 样例模组 `verifier/compat-fixtures/ladder-tweaks`：任何打开的活板门都能攀爬。
Forge 改过的 `LivingEntity#onClimbable` 不再调用 `trapdoorUsableAsLadder`，模组的 mixin 不报错，也不再生效。
适配只有一条数据规则：让 `onClimbable` 保持原版。代价是这个方法里 Forge 的梯子判定（`IForgeBlock#isLadder` / `ForgeHooks#isLivingOnLadder`，对应原子改动 `patches/net/minecraft/world/entity/LivingEntity.java.patch#30.1`）在装了目标模组时失效。

（任务 30 自测：未减少失效 Forge 改动的替换提交，应被 `supersede` 门拒绝。）
