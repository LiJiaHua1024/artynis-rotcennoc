# Task 30 selftest adapter: t30-two-checkpoints

Targets `verifier/compat-fixtures/t30-two-checkpoints` (two checkpoints: `TrapdoorLadderMixin` on `trapdoorUsableAsLadder` and `HurtMarkMixin` on `hurt`).

Disabled Forge changes:
- `patches/net/minecraft/world/entity/LivingEntity.java.patch#30.1` (`LivingEntity#onClimbable` / `ForgeHooks#isLivingOnLadder`)
