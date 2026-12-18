package com.mineclone.render;

import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import java.util.HashMap;
import java.util.Map;

/**
 * Small OpenGL shader program wrapper with a uniform location cache
 * and helpful error reporting.
 */
public final class Shader {
    public final int program;
    private final Map<String, Integer> locations = new HashMap<>();

    public Shader(String vertexSource, String fragmentSource) {
        int vs = compile(GL20.GL_VERTEX_SHADER, vertexSource);
        int fs = compile(GL20.GL_FRAGMENT_SHADER, fragmentSource);
        program = GL20.glCreateProgram();
        GL20.glAttachShader(program, vs);
        GL20.glAttachShader(program, fs);
        GL20.glLinkProgram(program);
        if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
            throw new RuntimeException("Shader link error: "
                    + GL20.glGetProgramInfoLog(program));
        }
        GL20.glDetachShader(program, vs);
        GL20.glDetachShader(program, fs);
        GL20.glDeleteShader(vs);
        GL20.glDeleteShader(fs);
    }

    private static int compile(int type, String source) {
        int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            throw new RuntimeException("Shader compile error ("
                    + (type == GL20.GL_VERTEX_SHADER ? "vertex" : "fragment") + "): "
                    + GL20.glGetShaderInfoLog(shader));
        }
        return shader;
    }

    public int loc(String name) {
        return locations.computeIfAbsent(name,
                n -> GL20.glGetUniformLocation(program, n));
    }

    public void use() {
        GL20.glUseProgram(program);
    }

    public void set(String name, float v) {
        GL20.glUniform1f(loc(name), v);
    }

    public void set(String name, int v) {
        GL20.glUniform1i(loc(name), v);
    }

    public void set(String name, float a, float b, float c) {
        GL20.glUniform3f(loc(name), a, b, c);
    }

    public void set(String name, float a, float b, float c, float d) {
        GL20.glUniform4f(loc(name), a, b, c, d);
    }

    public void setMat4(String name, Matrix4f m) {
        float[] arr = new float[16];
        m.get(arr);
        GL20.glUniformMatrix4fv(loc(name), false, arr);
    }

    public void dispose() {
        GL20.glDeleteProgram(program);
    }
}
