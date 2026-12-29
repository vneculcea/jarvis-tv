package tv.jarvis.home;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.TextureView;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * The cars, drawn by the graphics chip over the house that {@link House} draws. The models are not covered by this
 * project's MIT licence: see ASSETS.md for their makers and licences.
 */
final class Cars extends TextureView implements TextureView.SurfaceTextureListener {
    private static final int[] FILE = {R.raw.suv, R.raw.hatch};
    private static final String VERTEX = "uniform vec4 V;uniform vec4 T;uniform vec3 C;uniform float Z;uniform float X;uniform vec2 H;uniform float Y;varying float S;"
            // V: cos and sin of the turn, of the tilt. T: centre x, base y, scale, middle. C: the car's place.
            + "attribute vec4 p;attribute vec4 n;varying vec3 N;varying vec3 K;varying float G;"
            + "vec3 r(vec3 a){float u=a.x*V.x+a.z*V.y,v=a.z*V.x-a.x*V.y;return vec3(u,a.y*V.z-v*V.w,v*V.z+a.y*V.w);}"
            + "vec3 h(vec3 a){return vec3(a.x*H.x+a.z*H.y,a.y,a.z*H.x-a.x*H.y);}void main(){vec3 q=r(h(p.xyz*Z)+C+vec3(-X,0.,T.w));float w=(130.-q.z)/130.;"
            + "gl_Position=vec4((T.x/960.-1.)*w+q.x*T.z/960.,(1.-T.y/540.)*w+q.y*T.z/540.,1.095*w-.2095,w);"
            + "N=r(h(n.xyz));S=p.y*Z+C.y-Y;float k=floor(n.w+.5);G=(k==4.||k==5.||k>7.5)?1.:0.;"
            + "K=k<.5?vec3(.11,.60,.82):k<1.5?vec3(.02,.09,.14):k<2.5?vec3(.62,.88,.97):k<3.5?vec3(.01,.06,.10)"
            + ":k<4.5?vec3(.80,.97,1.):k<5.5?vec3(1.,.28,.22):k<6.5?vec3(.01,.03,.05):k<7.5?vec3(.35,.62,.74):k<8.5?vec3(1.,.70,.28):vec3(.05,.34,.46);}";
    private static final String FRAGMENT = "precision mediump float;varying vec3 N;varying vec3 K;varying float G;varying float S;uniform float A;"
            + "void main(){vec3 n=normalize(N);float l=mix(.36+.74*max(0.,dot(n,vec3(-.349,.599,.719))),1.,G);"
            + "float e=1.-min(1.,abs(n.z));e=e*e*e;float s=max(0.,dot(n,vec3(-.179,.404,.897)));s=s*s;s=s*s;s=s*s;s=s*s;s=s*s*.35;"
            + "gl_FragColor=vec4(K*l+e*vec3(.12,.5,.62)+s+max(0.,1.-abs(S)*2.5)*vec3(.6,.9,1.),1.)*A;}";

    private static final class Model { ByteBuffer points; Buffer order; int count, vbo, ibo; }

    private static Model[] models;
    private final FloatBuffer shut = ByteBuffer.allocateDirect(4 * 3 * 32).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final Handler gl;
    private final House house;
    private volatile boolean waiting;
    // Only on the drawing thread:
    private EGLDisplay display;
    private EGLContext context;
    private EGLSurface surface;
    private int program, uV, uT, uC, uZ, uX, uH, uY, uA, walls, wallPoints;

    Cars(Context c, House house) {
        super(c);
        this.house = house;
        HandlerThread t = new HandlerThread("cars");
        t.start();
        gl = new Handler(t.getLooper());
        setOpaque(false);
        setVisibility(GONE);
        setSurfaceTextureListener(this);
        Context app = c.getApplicationContext();
        gl.post(() -> load(app));
    }

    void close() { gl.getLooper().quitSafely(); }

    private static synchronized void load(Context c) {
        if (models != null) return;
        Model[] all = new Model[FILE.length];
        try {
            for (int i = 0; i < FILE.length; i++) {
                ByteArrayOutputStream o = new ByteArrayOutputStream(1 << 20);
                byte[] b = new byte[65536];
                try (InputStream in = c.getResources().openRawResource(FILE[i])) {
                    for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
                }
                ByteBuffer d = ByteBuffer.allocateDirect(o.size()).order(ByteOrder.nativeOrder());
                d.put(o.toByteArray());
                Model m = all[i] = new Model();
                int v = d.getInt(0);
                m.count = d.getInt(4);
                d.position(8).limit(8 + 12 * v);
                m.points = d.slice().order(ByteOrder.nativeOrder());
                d.limit(8 + 12 * v + 4 * m.count).position(8 + 12 * v);
                m.order = d.slice().order(ByteOrder.nativeOrder());
            }
            models = all;
        } catch (IOException | RuntimeException e) {
            Log.e("jarvis", "no cars", e);
        }
    }

    /** Draws the cars to match the house as it was just drawn; view is what {@link House#view} gave. */
    void frame(float[] view, float[][] park, float alpha) {
        if (alpha <= .02f) {
            if (getVisibility() != GONE) setVisibility(GONE);
            return;
        }
        if (getVisibility() != VISIBLE) setVisibility(VISIBLE);
        setAlpha(alpha);
        if (waiting) return;
        waiting = true;
        float[] v = view.clone();
        gl.post(() -> {
            waiting = false;
            if (surface != null && models != null) draw(v, park);
        });
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture t, int w, int h) {
        gl.post(() -> {
            try { open(t, w, h); } catch (RuntimeException e) { Log.e("jarvis", "cars", e); shut(); }
        });
    }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int h) { gl.post(() -> { if (surface != null) GLES20.glViewport(0, 0, w, h); }); }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture t) {}

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture t) {
        if (!gl.post(() -> { shut(); t.release(); })) return true;
        return false;
    }

    private void open(SurfaceTexture t, int w, int h) {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        EGL14.eglInitialize(display, new int[1], 0, new int[1], 0);
        EGLConfig[] c = new EGLConfig[1];
        int[] n = new int[1];
        for (int samples = 4; n[0] == 0 && samples >= 0; samples -= 4) {
            EGL14.eglChooseConfig(display, new int[] {EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                    EGL14.EGL_DEPTH_SIZE, 16, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SAMPLES, samples, EGL14.EGL_NONE}, 0, c, 0, 1, n, 0);
        }
        context = EGL14.eglCreateContext(display, c[0], EGL14.EGL_NO_CONTEXT, new int[] {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        surface = EGL14.eglCreateWindowSurface(display, c[0], t, new int[] {EGL14.EGL_NONE}, 0);
        if (!EGL14.eglMakeCurrent(display, surface, surface, context)) throw new IllegalStateException("egl " + EGL14.eglGetError());
        program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER, VERTEX));
        GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT));
        GLES20.glBindAttribLocation(program, 0, "p");
        GLES20.glBindAttribLocation(program, 1, "n");
        GLES20.glLinkProgram(program);
        GLES20.glUseProgram(program);
        uV = GLES20.glGetUniformLocation(program, "V");
        uT = GLES20.glGetUniformLocation(program, "T");
        uC = GLES20.glGetUniformLocation(program, "C");
        uZ = GLES20.glGetUniformLocation(program, "Z");
        uX = GLES20.glGetUniformLocation(program, "X");
        uH = GLES20.glGetUniformLocation(program, "H");
        uY = GLES20.glGetUniformLocation(program, "Y");
        uA = GLES20.glGetUniformLocation(program, "A");
        GLES20.glViewport(0, 0, w, h);
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glClearColor(0, 0, 0, 0);
        walls = 0;
        if (models == null) return;
        int[] id = new int[2];
        for (Model m : models) {
            GLES20.glGenBuffers(2, id, 0);
            m.vbo = id[0];
            m.ibo = id[1];
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, m.vbo);
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, m.points.capacity(), m.points, GLES20.GL_STATIC_DRAW);
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, m.ibo);
            GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, 4 * m.count, m.order, GLES20.GL_STATIC_DRAW);
        }
    }

    private static int shader(int type, String code) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, code);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException(GLES20.glGetShaderInfoLog(s));
        return s;
    }

    private void draw(float[] v, float[][] park) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
        GLES20.glUniform4f(uV, v[3], v[4], v[5], v[6]);
        GLES20.glUniform4f(uT, v[0], v[1], v[2], v[7]);
        GLES20.glUniform1f(uX, v[8]);
        GLES20.glUniform1f(uY, v[9]);
        GLES20.glUniform1f(uA, 1);
        GLES20.glUniform2f(uH, 1, 0);
        GLES20.glEnableVertexAttribArray(0);
        if (walls == 0) {
            float[] w = house.walls();
            if (w != null) {
                FloatBuffer b = ByteBuffer.allocateDirect(4 * w.length).order(ByteOrder.nativeOrder()).asFloatBuffer();
                b.put(w).position(0);
                int[] id = new int[1];
                GLES20.glGenBuffers(1, id, 0);
                walls = id[0];
                wallPoints = w.length / 3;
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, walls);
                GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, 4 * w.length, b, GLES20.GL_STATIC_DRAW);
            }
        }
        if (walls != 0) { // the house, unseen, so that it hides what is behind it
            GLES20.glColorMask(false, false, false, false);
            GLES20.glDisableVertexAttribArray(1);
            GLES20.glUniform3f(uC, 0, 0, 0);
            GLES20.glUniform1f(uZ, 1);
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, walls);
            GLES20.glVertexAttribPointer(0, 3, GLES20.GL_FLOAT, false, 0, 0);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, wallPoints);
            GLES20.glColorMask(true, true, true, true);
        }
        GLES20.glEnableVertexAttribArray(1);
        GLES20.glUniform1f(uZ, 1 / 2000f);
        for (float[] at : park) {
            if (at[0] == 0) continue;
            Model m = models[(int) at[5]];
            GLES20.glUniform2f(uH, at[3], at[4]);
            GLES20.glUniform3f(uC, at[1], 0, at[2]);
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, m.vbo);
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, m.ibo);
            GLES20.glVertexAttribPointer(0, 3, GLES20.GL_SHORT, false, 12, 0);
            GLES20.glVertexAttribPointer(1, 4, GLES20.GL_BYTE, false, 12, 8);
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, m.count, GLES20.GL_UNSIGNED_INT, 0);
        }
        if (v[10] < .98f) door(7 * v[10]);
        EGL14.eglSwapBuffers(display, surface);
    }

    /** The garage door over the cars, clear enough to see the car through it. */
    private void door(float low) {
        shut.clear();
        shut.put(new float[] {10.8f, low, .05f, 26.8f, low, .05f, 10.8f, 7, .05f, 26.8f, 7, .05f});
        for (int i = 0; i < 5; i++) {
            float y = low + (7 - low) * i / 4;
            shut.put(new float[] {10.8f, y, .08f, 26.8f, y, .08f});
        }
        for (int i = 0; i <= 8; i++) shut.put(new float[] {10.8f + 2 * i, low, .08f, 10.8f + 2 * i, 7, .08f});
        shut.position(0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glVertexAttribPointer(0, 3, GLES20.GL_FLOAT, false, 0, shut);
        GLES20.glDisableVertexAttribArray(1);
        GLES20.glUniform1f(uZ, 1);
        GLES20.glUniform3f(uC, 0, 0, 0);
        GLES20.glUniform2f(uH, 1, 0);
        GLES20.glUniform1f(uY, -99);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glDepthMask(false);
        GLES20.glVertexAttrib4f(1, 0, 0, 1, 9);
        GLES20.glUniform1f(uA, .3f);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glVertexAttrib4f(1, 0, 0, 1, 8);
        GLES20.glUniform1f(uA, .75f);
        GLES20.glLineWidth(2);
        GLES20.glDrawArrays(GLES20.GL_LINES, 4, 28);
        GLES20.glDepthMask(true);
        GLES20.glDisable(GLES20.GL_BLEND);
    }

    private void shut() {
        if (display == null) return;
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
        if (surface != null) EGL14.eglDestroySurface(display, surface);
        if (context != null) EGL14.eglDestroyContext(display, context);
        surface = null;
        context = null;
    }
}
