package horizon.observatory.satscope

import android.app.ActivityManager
import android.content.Context
import android.opengl.GLES30 as GL
import android.opengl.GLSurfaceView
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import horizon.satscope.TimeViewport
import java.nio.ByteBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

private const val BINS = 1024
private const val TILE = 1000
private const val LAYERS = 30
private const val CAPACITY = TILE * LAYERS

/** One immutable replay, unsigned R8 from −120 to 0 dBFS, one spectrum every 100 ms. */
@Composable
fun WaterfallRenderer(rows: ByteBuffer, view: TimeViewport, modifier: Modifier) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var unavailable by remember(context) {
        val version = context.getSystemService(ActivityManager::class.java)?.deviceConfigurationInfo?.reqGlEsVersion
        mutableStateOf((version ?: 0) < 0x30000)
    }
    if (unavailable) {
        Text("Waterfall unavailable · OpenGL ES 3.0 required", modifier)
        return
    }
    val surface = remember(context) { WaterfallSurface(context) { unavailable = true } }
    AndroidView(factory = { surface }, modifier = modifier, update = { it.show(rows, view) })
    DisposableEffect(surface, owner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> surface.onResume()
                Lifecycle.Event.ON_STOP -> surface.onPause()
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
}

private class WaterfallSurface(context: Context, private val failed: () -> Unit) :
    GLSurfaceView(context), GLSurfaceView.Renderer {
    @Volatile private var requestedRows: ByteBuffer? = null
    @Volatile private var viewport: TimeViewport? = null

    // Remaining state belongs solely to the GL thread.
    private var source: ByteBuffer? = null
    private lateinit var pixels: ByteBuffer
    private var uploaded = 0
    private var head = 0
    private var origin = 0
    private var windowLocation = 0
    private var ringLocation = 0
    private var ready = false

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(false)
        preserveEGLContextOnPause = true
        setRenderer(this)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun show(rows: ByteBuffer, view: TimeViewport) {
        if (requestedRows === rows && viewport == view) return
        require(rows.isDirect && rows.isReadOnly && rows.remaining() in BINS..CAPACITY * BINS && rows.remaining() % BINS == 0)
        requestedRows = rows
        viewport = view
        requestRender()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        source = null // A lost context needs the replay again, ordinary zoom and pan do not.
        head = 0
        val status = IntArray(1)
        val program = GL.glCreateProgram()
        fun attach(type: Int, code: String) {
            val shader = GL.glCreateShader(type)
            GL.glShaderSource(shader, code)
            GL.glCompileShader(shader)
            GL.glAttachShader(program, shader)
            GL.glDeleteShader(shader)
        }
        attach(GL.GL_VERTEX_SHADER, VERTEX)
        attach(GL.GL_FRAGMENT_SHADER, FRAGMENT)
        GL.glLinkProgram(program)
        GL.glGetProgramiv(program, GL.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            android.util.Log.e("SatScope", GL.glGetProgramInfoLog(program))
            return fail()
        }
        GL.glUseProgram(program)
        windowLocation = GL.glGetUniformLocation(program, "windowRows")
        ringLocation = GL.glGetUniformLocation(program, "ring")
        GL.glGenTextures(1, status, 0)
        val target = GL.GL_TEXTURE_2D_ARRAY
        GL.glBindTexture(target, status[0])
        GL.glTexStorage3D(target, 1, GL.GL_R8, BINS, TILE, LAYERS)
        GL.glTexParameteri(target, GL.GL_TEXTURE_MIN_FILTER, GL.GL_NEAREST)
        GL.glTexParameteri(target, GL.GL_TEXTURE_MAG_FILTER, GL.GL_NEAREST)
        if (GL.glGetError() != GL.GL_NO_ERROR) return fail()
        ready = true
    }

    private fun fail() {
        ready = false
        post { failed() }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) = GL.glViewport(0, 0, width, height)

    override fun onDrawFrame(gl: GL10?) {
        if (!ready) return
        val view = viewport ?: return
        val rows = requestedRows ?: return
        if (source !== rows) {
            source = rows
            pixels = rows.slice()
            origin = head
            uploaded = 0
        }
        val count = pixels.capacity() / BINS
        if (uploaded < count) {
            val n = minOf(TILE - head % TILE, count - uploaded)
            pixels.position(uploaded * BINS)
            GL.glTexSubImage3D(GL.GL_TEXTURE_2D_ARRAY, 0, 0, head % TILE, head / TILE,
                BINS, n, 1, GL.GL_RED, GL.GL_UNSIGNED_BYTE, pixels)
            if (GL.glGetError() != GL.GL_NO_ERROR) return fail()
            head = (head + n) % CAPACITY
            uploaded += n
            if (uploaded < count) requestRender()
        }
        GL.glUniform2f(windowLocation, view.startEpochMillis / 100f, view.durationMillis / 100f)
        GL.glUniform3i(ringLocation, origin, uploaded, count)
        GL.glDrawArrays(GL.GL_TRIANGLES, 0, 3)
    }
}

private const val VERTEX = """#version 300 es
out highp vec2 uv;
void main() {
    uv = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
    gl_Position = vec4(uv * 2.0 - 1.0, 0.0, 1.0);
}
"""

private const val FRAGMENT = """#version 300 es
precision highp float;
precision highp int;
in vec2 uv;
uniform highp sampler2DArray spectra;
uniform vec2 windowRows;
uniform ivec3 ring;
out vec4 color;
void main() {
    float t = windowRows.x + uv.x * windowRows.y;
    int row = min(int(floor(t + 0.5)), ring.z - 1);
    color = vec4(0.02, 0.04, 0.09, 1.0);
    if (t < 0.0 || t >= float(ring.z) || row >= ring.y) return;
    int slot = (ring.x + row) % $CAPACITY;
    int bin = min(int(uv.y * float($BINS)), $BINS - 1);
    float power = texelFetch(spectra, ivec3(bin, slot % $TILE, slot / $TILE), 0).r;
    vec3 cyan = vec3(0.03, 0.81, 0.89);
    vec3 base = mix(color.rgb, cyan, smoothstep(0.05, 0.65, power));
    color.rgb = mix(base, vec3(1.0, 0.87, 0.31), smoothstep(0.65, 0.94, power));
}
"""
