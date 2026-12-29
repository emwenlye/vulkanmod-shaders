package net.vulkanmodshaders;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Phase 2: translates legacy (OptiFine/Iris-style) shaderpack GLSL - #version 120,
 * attribute/varying, fixed-function built-ins (gl_Vertex, gl_Normal, gl_MultiTexCoord0/1,
 * gl_NormalMatrix, gl_TextureMatrix, ftransform(), gl_FragData[N], the legacy
 * textureND/shadowND-family sampling functions) into GLSL that an actual Vulkan SPIR-V
 * compiler accepts.
 *
 * This is a pure syntax/compilation transform, proven by running it against BSL Shaders'
 * real, complete gbuffers_basic.vsh/.fsh (with their real settings/library #include tree,
 * ~2000 lines once resolved) through shaderc's underlying glslang compiler and an
 * independent spirv-val check - both passed. It says nothing about rendering correctness:
 * the placeholder attributes/uniforms it introduces (vmsVertex, vmsNormal, vmsTextureMatrix0,
 * ...) aren't wired to real per-vertex data or real transform matrices yet - that's later
 * phases (vertex pipeline extension, standard-uniform wiring).
 *
 * VulkanMod's own GLSLParser (used for mod-registered vanilla RenderPipelines) solves a much
 * narrower version of this same problem and explicitly rejects anything it doesn't expect;
 * this is new, parallel logic sized for what real shaderpack source actually uses.
 */
public final class LegacyGlslTranslator {

    public enum Stage { VERTEX, FRAGMENT }

    private static final Set<String> OPAQUE_TYPES = Set.of(
            "sampler2D", "sampler3D", "samplerCube", "sampler2DShadow", "sampler2DArray");

    private static final String PREPEND_VERTEX = """
            in vec4 vmsVertex;
            in vec3 vmsNormal;
            in vec4 vmsColor;
            in vec4 vmsMultiTexCoord0;
            in vec4 vmsMultiTexCoord1;
            uniform mat4 vmsTextureMatrix0;
            uniform mat4 vmsTextureMatrix1;
            uniform mat3 vmsNormalMatrix;
            uniform mat4 vmsModelViewProjectionMatrix;""";

    private static final String PREPEND_FRAGMENT = """
            layout(location = 0) out vec4 vmsFragData0;
            layout(location = 1) out vec4 vmsFragData1;
            layout(location = 2) out vec4 vmsFragData2;
            layout(location = 3) out vec4 vmsFragData3;
            layout(location = 4) out vec4 vmsFragData4;""";

    // A declaration with no layout qualifier yet, e.g. "flat in vec4 color;" or
    // "out vec2 texCoord, lmCoord;" (legacy varying/attribute already renamed to in/out
    // by this point).
    private static final Pattern DECL = Pattern.compile(
            "^(\\s*)(flat\\s+)?(in|out)\\s+(\\w+)\\s+([\\w, ]+);\\s*$");
    private static final Pattern UNIFORM = Pattern.compile(
            "^(\\s*)uniform\\s+(\\w+)\\s+([\\w, ]+);\\s*$");

    private record Uniform(String type, String names) {}

    public static String translate(String source, Stage stage) {
        String s = source;

        s = s.replaceAll("#version\\s+120\\b", "#version 450");

        if (stage == Stage.VERTEX) {
            s = word("attribute").matcher(s).replaceAll("in");
        }
        s = word("varying").matcher(s).replaceAll(stage == Stage.VERTEX ? "out" : "in");

        s = s.replaceAll("\\bgl_TextureMatrix\\s*\\[\\s*0\\s*\\]", "vmsTextureMatrix0");
        s = s.replaceAll("\\bgl_TextureMatrix\\s*\\[\\s*1\\s*\\]", "vmsTextureMatrix1");
        s = word("gl_MultiTexCoord0").matcher(s).replaceAll("vmsMultiTexCoord0");
        s = word("gl_MultiTexCoord1").matcher(s).replaceAll("vmsMultiTexCoord1");
        s = word("gl_NormalMatrix").matcher(s).replaceAll("vmsNormalMatrix");
        s = word("gl_Normal").matcher(s).replaceAll("vmsNormal");
        s = word("gl_Color").matcher(s).replaceAll("vmsColor");
        s = word("gl_Vertex").matcher(s).replaceAll("vmsVertex");
        s = s.replaceAll("\\bftransform\\s*\\(\\s*\\)",
                Matcher.quoteReplacement("(vmsModelViewProjectionMatrix * vmsVertex)"));

        for (int i = 0; i < 5; i++) {
            s = s.replaceAll("\\bgl_FragData\\s*\\[\\s*" + i + "\\s*\\]", "vmsFragData" + i);
        }

        // Legacy sampling functions - all collapse onto the single overloaded texture() in
        // modern GLSL (on a shadow sampler it keeps doing the depth comparison shadow2D used
        // to do, same argument shapes).
        for (String legacy : new String[] {
                "texture2DProj", "texture2D", "texture3D", "textureCube", "shadow2DProj", "shadow2D" }) {
            s = word(legacy).matcher(s).replaceAll("texture");
        }

        s = insertAfterVersion(s, stage == Stage.VERTEX ? PREPEND_VERTEX : PREPEND_FRAGMENT);
        s = assignLocations(s);

        List<Uniform> plain = new ArrayList<>();
        List<Uniform> opaque = new ArrayList<>();
        s = collectUniforms(s, plain, opaque);
        String ubo = buildUboBlock(plain);
        String opaqueBindings = assignOpaqueBindings(opaque);
        return insertAfterVersion(s, (ubo + opaqueBindings).strip());
    }

    private static Pattern word(String name) {
        return Pattern.compile("\\b" + Pattern.quote(name) + "\\b");
    }

    private static String insertAfterVersion(String source, String toInsert) {
        if (toInsert.isBlank()) {
            return source;
        }
        String[] lines = source.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].strip().startsWith("#version")) {
                lines[i] = lines[i] + "\n" + toInsert;
                break;
            }
        }
        return String.join("\n", lines);
    }

    /**
     * Vulkan GLSL requires an explicit layout(location = N) on every in/out variable (no
     * implicit assignment, unlike desktop OpenGL). in and out are separate location
     * namespaces within one shader stage. A single shared layout qualifier on a
     * comma-separated declaration applies the SAME location to every name in it, not an
     * auto-incrementing one per name - "layout(location=1) out vec2 texCoord, lmCoord;" is
     * two outputs overlapping on location 1, not locations 1 and 2 - so each name needs its
     * own declaration with its own location.
     */
    private static String assignLocations(String source) {
        Map<String, Integer> nextLocation = new HashMap<>();
        nextLocation.put("in", 0);
        nextLocation.put("out", 0);

        StringBuilder result = new StringBuilder();
        String[] lines = source.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (i > 0) {
                result.append('\n');
            }
            if (line.strip().startsWith("layout")) {
                result.append(line);
                continue;
            }
            Matcher m = DECL.matcher(line);
            if (!m.matches()) {
                result.append(line);
                continue;
            }
            String indent = m.group(1);
            String flat = m.group(2) == null ? "" : m.group(2);
            String direction = m.group(3);
            String type = m.group(4);
            String[] names = m.group(5).split(",");
            boolean first = true;
            for (String rawName : names) {
                String name = rawName.strip();
                int loc = nextLocation.merge(direction, 1, Integer::sum) - 1;
                if (!first) {
                    result.append('\n');
                }
                first = false;
                result.append(indent).append("layout(location = ").append(loc).append(") ")
                        .append(flat).append(direction).append(' ').append(type).append(' ')
                        .append(name).append(';');
            }
        }
        return result.toString();
    }

    /**
     * Vulkan GLSL forbids non-opaque uniforms outside a block - every "uniform <type> name;"
     * in real shader source (not just this mod's own placeholders) needs to move into one.
     * Opaque (sampler) uniforms stay loose but still need an explicit binding, which desktop
     * GLSL also leaves implicit.
     */
    private static String collectUniforms(String source, List<Uniform> plain, List<Uniform> opaque) {
        StringBuilder kept = new StringBuilder();
        String[] lines = source.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            Matcher m = UNIFORM.matcher(line);
            if (m.matches()) {
                String type = m.group(2);
                String names = m.group(3);
                (OPAQUE_TYPES.contains(type) ? opaque : plain).add(new Uniform(type, names));
                continue;
            }
            if (i > 0) {
                kept.append('\n');
            }
            kept.append(line);
        }
        return kept.toString();
    }

    private static String buildUboBlock(List<Uniform> plainUniforms) {
        if (plainUniforms.isEmpty()) {
            return "";
        }
        StringBuilder body = new StringBuilder();
        for (Uniform u : plainUniforms) {
            body.append("    ").append(u.type()).append(' ').append(u.names()).append(";\n");
        }
        return "layout(binding = 0) uniform VmsUniforms {\n" + body + "};\n";
    }

    private static String assignOpaqueBindings(List<Uniform> opaqueUniforms) {
        StringBuilder out = new StringBuilder();
        int binding = 1;
        for (Uniform u : opaqueUniforms) {
            for (String rawName : u.names().split(",")) {
                String name = rawName.strip();
                out.append("layout(binding = ").append(binding++).append(") uniform ")
                        .append(u.type()).append(' ').append(name).append(";\n");
            }
        }
        return out.toString();
    }

    private LegacyGlslTranslator() {}
}
