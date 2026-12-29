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

    // Each placeholder is only declared if the construct it stands in for is actually used -
    // declaring all of them unconditionally would give every translated shader the same fixed
    // vertex-attribute/UBO interface whether it needs it or not, which real integrations (a
    // pipeline with no vertex buffer bound, no UBO wired up) can't just ignore: Vulkan requires
    // every declared shader interface variable to have a matching pipeline-side binding, unused
    // or not.
    private record Placeholder(String usagePattern, String declaration) {}

    private static final List<Placeholder> VERTEX_PLACEHOLDERS = List.of(
            new Placeholder("\\bgl_Vertex\\b|\\bftransform\\s*\\(", "in vec4 vmsVertex;"),
            new Placeholder("\\bgl_Normal\\b", "in vec3 vmsNormal;"),
            new Placeholder("\\bgl_Color\\b", "in vec4 vmsColor;"),
            new Placeholder("\\bgl_MultiTexCoord0\\b", "in vec4 vmsMultiTexCoord0;"),
            new Placeholder("\\bgl_MultiTexCoord1\\b", "in vec4 vmsMultiTexCoord1;"),
            new Placeholder("\\bgl_TextureMatrix\\s*\\[\\s*0\\s*\\]", "uniform mat4 vmsTextureMatrix0;"),
            new Placeholder("\\bgl_TextureMatrix\\s*\\[\\s*1\\s*\\]", "uniform mat4 vmsTextureMatrix1;"),
            new Placeholder("\\bgl_NormalMatrix\\b", "uniform mat3 vmsNormalMatrix;"),
            new Placeholder("\\bgl_ModelViewMatrix\\b", "uniform mat4 vmsModelViewMatrix;"),
            new Placeholder("\\bgl_ProjectionMatrix\\b", "uniform mat4 vmsProjectionMatrix;"),
            new Placeholder("\\bftransform\\s*\\(", "uniform mat4 vmsModelViewProjectionMatrix;"));

    private static final List<Placeholder> FRAGMENT_PLACEHOLDERS;
    static {
        List<Placeholder> fragData = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            fragData.add(new Placeholder("\\bgl_FragData\\s*\\[\\s*" + i + "\\s*\\]",
                    "layout(location = " + i + ") out vec4 vmsFragData" + i + ";"));
        }
        // gl_FragColor is the legacy single-output equivalent of gl_FragData[0] - a shader
        // uses one convention or the other, never both, so sharing location 0 is safe.
        fragData.add(new Placeholder("\\bgl_FragColor\\b", "layout(location = 0) out vec4 vmsFragColor;"));
        FRAGMENT_PLACEHOLDERS = List.copyOf(fragData);
    }

    private static String buildPrepend(String originalSource, List<Placeholder> placeholders) {
        StringBuilder out = new StringBuilder();
        for (Placeholder p : placeholders) {
            if (Pattern.compile(p.usagePattern()).matcher(originalSource).find()) {
                out.append(p.declaration()).append('\n');
            }
        }
        return out.toString();
    }

    // A declaration with no layout qualifier yet, e.g. "flat in vec4 color;" or
    // "out vec2 texCoord, lmCoord;" (legacy varying/attribute already renamed to in/out
    // by this point).
    private static final Pattern DECL = Pattern.compile(
            "^(\\s*)(flat\\s+)?(in|out)\\s+(\\w+)\\s+([\\w, ]+);\\s*$");
    private static final Pattern UNIFORM = Pattern.compile(
            "^(\\s*)uniform\\s+(\\w+)\\s+([\\w, ]+);\\s*$");

    private record Uniform(String type, String names) {}

    public static String translate(String source, Stage stage) {
        String prepend = buildPrepend(source, stage == Stage.VERTEX ? VERTEX_PLACEHOLDERS : FRAGMENT_PLACEHOLDERS);

        String s = source;

        // Matches any pre-150 (compatibility-profile) version directive, with or without a
        // trailing profile keyword (e.g. "#version 130" or "#version 430 compatibility") - BSL
        // alone uses both 120 and 130 across its own files. Must not let \s span newlines here
        // (the default for Pattern) - it previously ate the next line's first token as if it
        // were a profile keyword.
        s = s.replaceAll("(?m)^#version[ \\t]+1[0-4][0-9](?:[ \\t]+\\w+)?[ \\t]*$", "#version 450");

        if (stage == Stage.VERTEX) {
            s = word("attribute").matcher(s).replaceAll("in");
        }
        s = word("varying").matcher(s).replaceAll(stage == Stage.VERTEX ? "out" : "in");

        s = s.replaceAll("\\bgl_TextureMatrix\\s*\\[\\s*0\\s*\\]", "vmsTextureMatrix0");
        s = s.replaceAll("\\bgl_TextureMatrix\\s*\\[\\s*1\\s*\\]", "vmsTextureMatrix1");
        s = word("gl_MultiTexCoord0").matcher(s).replaceAll("vmsMultiTexCoord0");
        s = word("gl_MultiTexCoord1").matcher(s).replaceAll("vmsMultiTexCoord1");
        s = word("gl_NormalMatrix").matcher(s).replaceAll("vmsNormalMatrix");
        s = word("gl_ModelViewMatrix").matcher(s).replaceAll("vmsModelViewMatrix");
        s = word("gl_ProjectionMatrix").matcher(s).replaceAll("vmsProjectionMatrix");
        s = word("gl_Normal").matcher(s).replaceAll("vmsNormal");
        s = word("gl_Color").matcher(s).replaceAll("vmsColor");
        s = word("gl_Vertex").matcher(s).replaceAll("vmsVertex");
        s = s.replaceAll("\\bftransform\\s*\\(\\s*\\)",
                Matcher.quoteReplacement("(vmsModelViewProjectionMatrix * vmsVertex)"));

        for (int i = 0; i < 5; i++) {
            s = s.replaceAll("\\bgl_FragData\\s*\\[\\s*" + i + "\\s*\\]", "vmsFragData" + i);
        }
        s = word("gl_FragColor").matcher(s).replaceAll("vmsFragColor");

        // OptiFine/Iris-era convention names the primary block/item texture sampler literally
        // "texture" (e.g. "uniform sampler2D texture;") - legal in legacy compatibility-profile
        // GLSL, but a straight collision with the reserved texture() builtin in modern/Vulkan
        // GLSL ("can't use function syntax on variable"). Rename the variable out of the way
        // before renaming any legacy sampling function TO texture() below - word-boundary
        // matching already keeps this from touching texture2D/texture3D/textureCube etc. (no
        // boundary between "texture" and a following digit or letter).
        s = word("texture").matcher(s).replaceAll("vmsTextureSampler");

        // shadow2D/shadow2DProj traditionally returned a vec4 (the comparison result
        // replicated across all 4 components), so legacy source commonly swizzles the result
        // ("shadow2D(tex, pos).z" from the same vec4). The direct modern replacement,
        // texture() on a sampler2DShadow, returns a plain float instead - any trailing
        // single/multi-component swizzle on the old call needs to be dropped, not carried over,
        // or it ends up indexing into a scalar.
        s = s.replaceAll("\\bshadow2DProj\\s*\\(([^()]*)\\)\\s*\\.[xyzwrgba]+\\b", "texture($1)");
        s = s.replaceAll("\\bshadow2DProj\\s*\\(([^()]*)\\)", "texture($1)");
        s = s.replaceAll("\\bshadow2D\\s*\\(([^()]*)\\)\\s*\\.[xyzwrgba]+\\b", "texture($1)");
        s = s.replaceAll("\\bshadow2D\\s*\\(([^()]*)\\)", "texture($1)");

        // Legacy sampling functions - all collapse onto the single overloaded texture() in
        // modern GLSL. The LOD-explicit variants collapse onto textureLod() the same way.
        for (String legacy : new String[] { "texture2DProj", "texture2D", "texture3D", "textureCube" }) {
            s = word(legacy).matcher(s).replaceAll("texture");
        }
        for (String legacy : new String[] { "texture2DLod", "texture3DLod", "textureCubeLod" }) {
            s = word(legacy).matcher(s).replaceAll("textureLod");
        }
        for (String legacy : new String[] { "texture2DGradARB", "texture2DGrad", "textureGradARB" }) {
            s = word(legacy).matcher(s).replaceAll("textureGrad");
        }

        s = insertAfterVersion(s, prepend.strip());
        s = assignLocations(s);

        List<Uniform> plain = new ArrayList<>();
        List<Uniform> opaque = new ArrayList<>();
        s = collectUniforms(s, plain, opaque);
        String ubo = buildUboBlock(plain);
        // Binding 0 is only reserved for the UBO if one actually exists - a shader with no
        // plain uniforms (just samplers) gets samplers starting at binding 0, matching the
        // convention PipelineConfig's own "samplers" list already uses elsewhere in this mod.
        String opaqueBindings = assignOpaqueBindings(opaque, plain.isEmpty() ? 0 : 1);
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

    private static String assignOpaqueBindings(List<Uniform> opaqueUniforms, int startBinding) {
        StringBuilder out = new StringBuilder();
        int binding = startBinding;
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
