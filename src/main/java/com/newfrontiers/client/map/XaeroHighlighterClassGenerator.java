// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.client.map;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Constructor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Generates a tiny subclass of the optional Xaero ChunkHighlighter abstract class at runtime.
 * New Frontiers never links against Xaero classes at compile time or bundles Xaero code.
 */
final class XaeroHighlighterClassGenerator {
    static final String GENERATED_NAME = "com/newfrontiers/client/map/GeneratedFactionBorderHighlighter";
    private static final String BRIDGE = "com/newfrontiers/client/map/XaeroBorderHighlighter";
    private static final String SUPER = "xaero/map/highlight/ChunkHighlighter";
    private static final String RESOURCE_KEY = "net/minecraft/resources/ResourceKey";
    private static final String COMPONENT = "net/minecraft/network/chat/Component";
    private static final String LIST = "java/util/List";

    private static Class<?> generatedClass;

    private XaeroHighlighterClassGenerator() {
    }

    static synchronized Object create(XaeroBorderHighlighter bridge) throws Exception {
        if (generatedClass == null) generatedClass = generate();
        Constructor<?> constructor = generatedClass.getConstructor(XaeroBorderHighlighter.class);
        return constructor.newInstance(bridge);
    }

    private static Class<?> generate() throws Exception {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS) {
            @Override
            protected String getCommonSuperClass(String type1, String type2) {
                return "java/lang/Object";
            }
        };
        cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, GENERATED_NAME, null,
                SUPER, null);
        cw.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL, "bridge", "L" + BRIDGE + ";", null, null)
                .visitEnd();

        MethodVisitor init = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(L" + BRIDGE + ";)V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitInsn(Opcodes.ICONST_1);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, SUPER, "<init>", "(Z)V", false);
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitVarInsn(Opcodes.ALOAD, 1);
        init.visitFieldInsn(Opcodes.PUTFIELD, GENERATED_NAME, "bridge", "L" + BRIDGE + ";");
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();

        method(cw, Opcodes.ACC_PROTECTED, "getColors",
                "(L" + RESOURCE_KEY + ";II)[I", "colors", Opcodes.ARETURN);
        method(cw, Opcodes.ACC_PUBLIC, "regionHasHighlights",
                "(L" + RESOURCE_KEY + ";II)Z", "regionHasHighlights", Opcodes.IRETURN);
        method(cw, Opcodes.ACC_PUBLIC, "calculateRegionHash",
                "(L" + RESOURCE_KEY + ";II)I", "calculateRegionHash", Opcodes.IRETURN);
        method(cw, Opcodes.ACC_PUBLIC, "chunkIsHighlit",
                "(L" + RESOURCE_KEY + ";II)Z", "chunkIsHighlit", Opcodes.IRETURN);
        method(cw, Opcodes.ACC_PUBLIC, "getChunkHighlightSubtleTooltip",
                "(L" + RESOURCE_KEY + ";II)L" + COMPONENT + ";", "subtleTooltip", Opcodes.ARETURN);
        method(cw, Opcodes.ACC_PUBLIC, "getChunkHighlightBluntTooltip",
                "(L" + RESOURCE_KEY + ";II)L" + COMPONENT + ";", "bluntTooltip", Opcodes.ARETURN);
        method(cw, Opcodes.ACC_PUBLIC, "addMinimapBlockHighlightTooltips",
                "(L" + LIST + ";L" + RESOURCE_KEY + ";III)V", "addMinimapTooltips", Opcodes.RETURN);
        cw.visitEnd();
        byte[] bytes = cw.toByteArray();
        return MethodHandles.lookup().defineClass(bytes);
    }

    private static void method(ClassWriter cw, int access, String name, String descriptor,
                               String bridgeMethod, int returnOpcode) {
        MethodVisitor mv = cw.visitMethod(access, name, descriptor, null, null);
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitFieldInsn(Opcodes.GETFIELD, GENERATED_NAME, "bridge", "L" + BRIDGE + ";");
        int slot = 1;
        for (int i = 0; i < countArgs(descriptor); i++) {
            String arg = argumentDescriptor(descriptor, i);
            switch (arg) {
                case "I" -> mv.visitVarInsn(Opcodes.ILOAD, slot++);
                case "L" + RESOURCE_KEY + ";" -> mv.visitVarInsn(Opcodes.ALOAD, slot++);
                case "L" + LIST + ";" -> mv.visitVarInsn(Opcodes.ALOAD, slot++);
                default -> throw new IllegalArgumentException("unsupported descriptor arg " + arg);
            }
        }
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, BRIDGE, bridgeMethod, descriptor, false);
        mv.visitInsn(returnOpcode);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static int countArgs(String descriptor) {
        String args = descriptor.substring(descriptor.indexOf('(') + 1, descriptor.indexOf(')'));
        int count = 0;
        for (int i = 0; i < args.length(); i++) {
            char c = args.charAt(i);
            if (c == 'L') {
                i = args.indexOf(';', i);
                count++;
            } else if (c == 'I' || c == 'Z' || c == 'B' || c == 'C' || c == 'S' || c == 'J' || c == 'D' || c == 'F') {
                count++;
            } else if (c == '[') {
                while (args.charAt(i) == '[') i++;
                if (args.charAt(i) == 'L') i = args.indexOf(';', i);
                count++;
            }
        }
        return count;
    }

    private static String argumentDescriptor(String descriptor, int index) {
        String args = descriptor.substring(descriptor.indexOf('(') + 1, descriptor.indexOf(')'));
        int count = 0;
        for (int i = 0; i < args.length(); i++) {
            int start = i;
            if (args.charAt(i) == 'L') {
                i = args.indexOf(';', i);
            } else if (args.charAt(i) == '[') {
                while (args.charAt(i) == '[') i++;
                if (args.charAt(i) == 'L') i = args.indexOf(';', i);
            }
            if (count == index) return args.substring(start, i + 1);
            count++;
        }
        throw new IllegalArgumentException("argument index out of range");
    }
}
