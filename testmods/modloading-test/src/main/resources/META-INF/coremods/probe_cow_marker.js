function initializeCoreMod() {
    var Opcodes = Java.type('org.objectweb.asm.Opcodes');
    var FieldNode = Java.type('org.objectweb.asm.tree.FieldNode');
    return {
        'cow_marker_field': {
            'target': {
                'type': 'CLASS',
                'name': 'net.minecraft.world.entity.animal.Cow'
            },
            'transformer': function(classNode) {
                classNode.fields.add(new FieldNode(
                    Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                    'ARTYNIS_COREMOD_MARKER',
                    'Ljava/lang/String;',
                    null,
                    'coremod_applied_v1'
                ));
                return classNode;
            }
        }
    };
}
