package com.cardboard.steamvr

import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

class CardboardRenderer(
    private val headTracker: HeadTracker,
    private val demoMode: Boolean,
    private val distortionEnabled: Boolean,
    private val monoInput: Boolean,
    private val k1: Float,
    private val onVideoSurfaceReady: (Surface) -> Unit
) : GLSurfaceView.Renderer {

    private var screenWidth = 1920
    private var screenHeight = 1080

    // Video stream GL objects
    private var videoProgram = 0
    private var videoTextureId = 0
    private var surfaceTexture: SurfaceTexture? = null
    @Volatile
    private var frameAvailable = false

    private val quadBuffer: FloatBuffer = ByteBuffer.allocateDirect(16 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .put(
            floatArrayOf(
                -1f, -1f, 0f, 1f,
                 1f, -1f, 1f, 1f,
                -1f,  1f, 0f, 0f,
                 1f,  1f, 1f, 0f
            )
        ).apply { position(0) }

    // Demo 3D room GL objects
    private var demoProgram = 0
    private var demoLineBuffer: FloatBuffer? = null
    private var demoVertexCount = 0
    private val projMatrix = FloatArray(16)
    private val viewMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0.02f, 0.03f, 0.06f, 1f)

        if (demoMode) {
            setupDemoScene()
        } else {
            setupVideoPipeline()
        }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        screenWidth = width.coerceAtLeast(2)
        screenHeight = height.coerceAtLeast(2)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        val halfW = screenWidth / 2
        if (demoMode) {
            drawDemoEye(0, 0, halfW, screenHeight, -0.032f)
            drawDemoEye(halfW, 0, halfW, screenHeight, +0.032f)
        } else {
            surfaceTexture?.let { st ->
                if (frameAvailable) {
                    frameAvailable = false
                    st.updateTexImage()
                }
            }
            drawVideoEye(0, 0, halfW, screenHeight, isRightEye = false)
            drawVideoEye(halfW, 0, halfW, screenHeight, isRightEye = true)
        }
    }

    private fun setupVideoPipeline() {
        val tex = IntArray(1)
        GLES30.glGenTextures(1, tex, 0)
        videoTextureId = tex[0]
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoTextureId)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        val st = SurfaceTexture(videoTextureId)
        st.setOnFrameAvailableListener { frameAvailable = true }
        surfaceTexture = st
        onVideoSurfaceReady(Surface(st))

        val vs = """
            #version 300 es
            layout(location = 0) in vec2 aPos;
            layout(location = 1) in vec2 aUv;
            out vec2 vUv;
            void main() {
                gl_Position = vec4(aPos, 0.0, 1.0);
                vUv = aUv;
            }
        """.trimIndent()

        val fs = """
            #version 300 es
            #extension GL_OES_EGL_image_external_essl3 : require
            precision mediump float;
            in vec2 vUv;
            out vec4 fragColor;
            uniform samplerExternalOES uTex;
            uniform float uEyeOffset;
            uniform float uEyeScale;
            uniform float uK1;
            uniform int uDistort;

            vec2 barrelDistort(vec2 uv, float k1) {
                vec2 p = uv * 2.0 - 1.0;
                float r2 = dot(p, p);
                float k2 = k1 * 0.25;
                vec2 d = p * (1.0 + k1 * r2 + k2 * r2 * r2);
                return d * 0.5 + 0.5;
            }

            void main() {
                vec2 uv = vUv;
                if (uDistort == 1) {
                    uv = barrelDistort(uv, uK1);
                }
                if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) {
                    fragColor = vec4(0.0, 0.0, 0.0, 1.0);
                    return;
                }
                vec2 sampleUv = vec2(uv.x * uEyeScale + uEyeOffset, uv.y);
                fragColor = texture(uTex, sampleUv);
            }
        """.trimIndent()

        videoProgram = linkProgram(vs, fs)
    }

    private fun drawVideoEye(x: Int, y: Int, w: Int, h: Int, isRightEye: Boolean) {
        GLES30.glViewport(x, y, w, h)
        GLES30.glUseProgram(videoProgram)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoTextureId)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(videoProgram, "uTex"), 0)

        val eyeScale = if (monoInput) 1.0f else 0.5f
        val eyeOffset = if (monoInput) 0.0f else if (isRightEye) 0.5f else 0.0f
        GLES30.glUniform1f(GLES30.glGetUniformLocation(videoProgram, "uEyeScale"), eyeScale)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(videoProgram, "uEyeOffset"), eyeOffset)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(videoProgram, "uK1"), k1)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(videoProgram, "uDistort"), if (distortionEnabled) 1 else 0)

        quadBuffer.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, quadBuffer)

        quadBuffer.position(2)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, quadBuffer)

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun setupDemoScene() {
        val vs = """
            #version 300 es
            layout(location = 0) in vec3 aPos;
            layout(location = 1) in vec3 aCol;
            uniform mat4 uMvp;
            out vec3 vCol;
            void main() {
                gl_Position = uMvp * vec4(aPos, 1.0);
                vCol = aCol;
            }
        """.trimIndent()

        val fs = """
            #version 300 es
            precision mediump float;
            in vec3 vCol;
            out vec4 fragColor;
            void main() {
                fragColor = vec4(vCol, 1.0);
            }
        """.trimIndent()

        demoProgram = linkProgram(vs, fs)

        val verts = ArrayList<Float>()
        fun addLine(x1: Float, y1: Float, z1: Float, x2: Float, y2: Float, z2: Float, r: Float, g: Float, b: Float) {
            verts.addAll(listOf(x1, y1, z1, r, g, b, x2, y2, z2, r, g, b))
        }

        // Floor and ceiling grid
        for (i in -10..10) {
            val f = i.toFloat()
            addLine(f, -1.6f, -10f, f, -1.6f, 10f, 0.15f, 0.65f, 0.95f)
            addLine(-10f, -1.6f, f, 10f, -1.6f, f, 0.15f, 0.65f, 0.95f)
            addLine(f, 3.0f, -10f, f, 3.0f, 10f, 0.25f, 0.2f, 0.55f)
            addLine(-10f, 3.0f, f, 10f, 3.0f, f, 0.25f, 0.2f, 0.55f)
        }

        // Front target reticle
        addLine(-0.5f, -0.5f, -3f, 0.5f, -0.5f, -3f, 0.2f, 1.0f, 0.6f)
        addLine(0.5f, -0.5f, -3f, 0.5f, 0.5f, -3f, 0.2f, 1.0f, 0.6f)
        addLine(0.5f, 0.5f, -3f, -0.5f, 0.5f, -3f, 0.2f, 1.0f, 0.6f)
        addLine(-0.5f, 0.5f, -3f, -0.5f, -0.5f, -3f, 0.2f, 1.0f, 0.6f)

        demoVertexCount = verts.size / 6
        demoLineBuffer = ByteBuffer.allocateDirect(verts.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                for (v in verts) put(v)
                position(0)
            }
    }

    private fun drawDemoEye(x: Int, y: Int, w: Int, h: Int, eyeOffsetX: Float) {
        GLES30.glViewport(x, y, w, h)
        GLES30.glUseProgram(demoProgram)

        val aspect = w.toFloat() / h.toFloat().coerceAtLeast(1f)
        Matrix.perspectiveM(projMatrix, 0, 90f, aspect, 0.1f, 50f)

        val rot = FloatArray(16)
        synchronized(headTracker.rotationMatrix) {
            System.arraycopy(headTracker.rotationMatrix, 0, rot, 0, 16)
        }

        val eyeTrans = FloatArray(16)
        Matrix.setIdentityM(eyeTrans, 0)
        Matrix.translateM(eyeTrans, 0, -eyeOffsetX, 0f, 0f)
        Matrix.multiplyMM(viewMatrix, 0, eyeTrans, 0, rot, 0)
        Matrix.multiplyMM(mvpMatrix, 0, projMatrix, 0, viewMatrix, 0)

        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(demoProgram, "uMvp"), 1, false, mvpMatrix, 0)

        val buf = demoLineBuffer ?: return
        buf.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 24, buf)

        buf.position(3)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 24, buf)

        GLES30.glDrawArrays(GLES30.GL_LINES, 0, demoVertexCount)
    }

    private fun linkProgram(vsSrc: String, fsSrc: String): Int {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vsSrc)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fsSrc)
        val prog = GLES30.glCreateProgram()
        GLES30.glAttachShader(prog, vs)
        GLES30.glAttachShader(prog, fs)
        GLES30.glLinkProgram(prog)
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, src)
        GLES30.glCompileShader(shader)
        return shader
    }
}
