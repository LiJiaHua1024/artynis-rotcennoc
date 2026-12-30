# Worse baseline adapter for sample-bow-guard (keep_vanilla)

Reverts `LivingEntity#isBlocking` (`m_21254_()Z`) to vanilla, disabling Forge atomic change `patches/net/minecraft/world/entity/LivingEntity.java.patch#57.1` (`ToolActions.SHIELD_BLOCK`).
