package net.nilgiri.imclient.raid.filament

import android.content.Context
import android.graphics.Bitmap
import android.view.Choreographer
import android.view.Surface
import android.view.SurfaceView
import com.google.android.filament.Box
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import com.google.android.filament.VertexBuffer
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.android.UiHelper
import net.nilgiri.imclient.raid.RaidCameraMode
import net.nilgiri.imclient.raid.RaidClipAction
import net.nilgiri.imclient.raid.RaidDeathClipProgress
import net.nilgiri.imclient.raid.RaidPlayMode
import net.nilgiri.imclient.raid.RaidCharacterAnimator
import net.nilgiri.imclient.raid.RaidEntityMotionSmoother
import net.nilgiri.imclient.raid.RaidLocalMovePredictor
import net.nilgiri.imclient.raid.RaidCharacterModel
import net.nilgiri.imclient.raid.RaidCharacterModels
import net.nilgiri.imclient.raid.RaidGait
import net.nilgiri.imclient.raid.RaidLocomotion
import net.nilgiri.imclient.raid.RaidLocomotionDetector
import net.nilgiri.imclient.raid.RaidEntity
import net.nilgiri.imclient.raid.RaidEntityKind
import net.nilgiri.imclient.raid.RaidMath
import net.nilgiri.imclient.raid.RaidPerimeterWall
import net.nilgiri.imclient.raid.RaidUiState
import net.nilgiri.imclient.raid.RaidWorld
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.PI

class RaidFilamentRenderer(private val context: Context) : Choreographer.FrameCallback {
    private val engine: Engine
    private val renderer: Renderer
    private val scene: Scene
    private val view: View
    private val camera: Camera
    private val cameraEntity: Int
    private val uiHelper: UiHelper
    private var swapChain: SwapChain? = null
    private var surfaceView: SurfaceView? = null
    private var viewportWidth = 1
    private var viewportHeight = 1

    private lateinit var litColor: Material
    private lateinit var litTexture: Material
    private lateinit var litTextureFade: Material
    private lateinit var unlitBillboard: Material
    private lateinit var unlitColor: Material

    private var hexTexture: Texture? = null
    private var brickTexture: Texture? = null
    private var entranceTexture: Texture? = null
    private val sampler: TextureSampler
    private val clampSampler: TextureSampler

    private val gpuMeshes = mutableListOf<GpuMesh>()
    private val materialInstances = RaidMaterialInstanceLedger<MaterialInstance>()
    private var destroyed = false
    private val entities = mutableMapOf<String, EntityVisual>()

    /**
     * Death clip progress of the local player's model (or their corpse), from the loaded clip.
     * Null when the local model is missing or not playing a death clip.
     */
    val localDeathClipProgress: RaidDeathClipProgress?
        get() {
            val selfId = lastSelfId ?: return null
            for (id in listOf(selfId, "corpse-$selfId")) {
                val visual = entities[id] ?: continue
                val animator = visual.animator
                if (animator.action != RaidClipAction.death) continue
                val character = visual.character ?: continue
                val duration = character.clipDuration[animator.clip] ?: continue
                if (duration <= 0f) continue
                return RaidDeathClipProgress(duration.toDouble(), animator.currentTime.toDouble())
            }
            return null
        }
    private var lastSelfId: String? = null
    private val motionSmoother = RaidEntityMotionSmoother()
    private val localPredictor = RaidLocalMovePredictor()
    var localMoveProvider: (() -> Triple<Double, Double, Double>)? = null
    /** Current predicted local-player position in live mode, or null before the first server tick. */
    val localPredictedPosition: Pair<Double, Double>?
        get() = if (localPredictor.isInitialized) localPredictor.x to localPredictor.z else null
    private var floorEntity = 0
    private var wallEntities = mutableMapOf<RaidPerimeterWall, Int>()
    private var wallFadeInstances = mutableMapOf<RaidPerimeterWall, MaterialInstance>()
    private var wallOpaqueInstances = mutableMapOf<RaidPerimeterWall, MaterialInstance>()
    private var targetRing = 0
    private var aoeRing = 0
    private var entranceMarker = 0
    private var mapLength = 0.0
    private var mapWidth = 0.0
    private var latest: RaidUiState? = null
    private val labelCache = mutableMapOf<String, Pair<Texture, Float>>()
    private val labelShadowCache = mutableMapOf<String, Texture>()
    private val retainedBuffers = mutableListOf<ByteBuffer>()
    private lateinit var characters: RaidCharacterLibrary
    private var lastFrameNanos = 0L

    var onTapEntity: ((String) -> Unit)? = null

    companion object {
        /** World height of a nameplate after scaling the unit 1×1 billboard quad. */
        const val LABEL_WORLD_HEIGHT = 3.8f / 4f
        const val LABEL_CLEARANCE = 0.45f
        /** Nameplate drop shadow stays about this many screen pixels down and right. */
        const val NAMEPLATE_SHADOW_PIXELS = 2f
        /** Temporary sandbox-only toggle: draw the old cylinder/cone beside each character to compare heights. */
        const val SHOW_SANDBOX_HEIGHT_REFERENCE = false
        private const val SANDBOX_HEIGHT_REF_GAP = 1.75f

        init {
            RaidFilamentNative.ensureLoaded()
        }
    }

    init {
        RaidFilamentNative.ensureLoaded()
        sampler = TextureSampler(
            TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR,
            TextureSampler.MagFilter.LINEAR,
            TextureSampler.WrapMode.REPEAT,
        )
        clampSampler = TextureSampler(
            TextureSampler.MinFilter.LINEAR,
            TextureSampler.MagFilter.LINEAR,
            TextureSampler.WrapMode.CLAMP_TO_EDGE,
        )
        uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK)
        engine = Engine.create()
        characters = RaidCharacterLibrary(context, engine)
        renderer = engine.createRenderer()
        scene = engine.createScene()
        view = engine.createView()
        cameraEntity = EntityManager.get().create()
        camera = engine.createCamera(cameraEntity)
        view.scene = scene
        view.camera = camera
        // Post-processing runs Filament's tone mapping and linear-to-sRGB OETF.
        // Without it, SRGB8_A8 textures (decoded to linear on sample) output raw linear RGB,
        // crushing mid-dark character textures. Keep AA off for mobile GPU performance.
        view.isPostProcessingEnabled = true
        view.antiAliasing = View.AntiAliasing.NONE
        renderer.clearOptions = Renderer.ClearOptions().apply {
            clear = true
            clearColor = doubleArrayOf(0.08, 0.10, 0.14, 1.0)
        }
        loadMaterials()
        hexTexture = uploadBitmap(RaidTextures.hexFloor(), mipmaps = true)
        brickTexture = uploadBitmap(RaidTextures.brickWall(), mipmaps = true)
        entranceTexture = uploadBitmap(RaidTextures.entranceMarker(), mipmaps = false)
        addLights()
        targetRing = addMesh(RaidMeshes.ring(1f, 0.08f), materialInstances.track(unlitColor.createInstance()).also {
            it.setParameter("baseColor", 1f, 0.92f, 0.2f, 0.9f)
        })
        aoeRing = addMesh(RaidMeshes.ring(1f, 0.12f), materialInstances.track(unlitColor.createInstance()).also {
            it.setParameter("baseColor", 1f, 0.55f, 0.15f, 0.7f)
        })
        entranceMarker = addMesh(
            RaidMeshes.semicircleDisk(RaidMath.entranceOuterRadius.toFloat(), segments = 48),
            materialInstances.track(unlitBillboard.createInstance()).also { instance ->
                entranceTexture?.let { instance.setParameter("albedo", it, clampSampler) }
            },
        )
        setVisible(targetRing, false)
        setVisible(aoeRing, false)
        setVisible(entranceMarker, false)
    }

    fun attach(surfaceView: SurfaceView) {
        this.surfaceView = surfaceView
        uiHelper.renderCallback = object : UiHelper.RendererCallback {
            override fun onNativeWindowChanged(surface: Surface) {
                swapChain?.let { engine.destroySwapChain(it) }
                swapChain = engine.createSwapChain(surface, uiHelper.swapChainFlags)
            }

            override fun onDetachedFromSurface() {
                swapChain?.let {
                    engine.destroySwapChain(it)
                    engine.flushAndWait()
                    swapChain = null
                }
            }

            override fun onResized(width: Int, height: Int) {
                viewportWidth = max(width, 1)
                viewportHeight = max(height, 1)
                view.viewport = Viewport(0, 0, viewportWidth, viewportHeight)
                applyProjection()
            }
        }
        uiHelper.attachTo(surfaceView)
        Choreographer.getInstance().postFrameCallback(this)
    }

    fun detach() {
        Choreographer.getInstance().removeFrameCallback(this)
        uiHelper.detach()
    }

    fun apply(state: RaidUiState) {
        latest = state
        val world = state.world
        lastSelfId = world.selfId
        if (world.map.length != mapLength || world.map.width != mapWidth || floorEntity == 0) {
            rebuildMap(world)
        }
        val now = System.currentTimeMillis() / 1000.0
        val seen = mutableSetOf<String>()
        for (entity in world.entities) {
            seen += entity.id
            val visual = entities.getOrPut(entity.id) { createEntity(entity) }
            updateEntity(visual, entity, world, state, now)
        }
        val gone = entities.keys.filter { it !in seen }
        for (id in gone) {
            entities.remove(id)?.let { destroyVisual(it) }
            motionSmoother.remove(id)
        }
        val nowSec = System.nanoTime() / 1e9
        val tickInterval = 1.0 / world.tickHz.coerceAtLeast(1.0)
        updateTargetRing(state, nowSec, tickInterval, interpolate = state.mode == RaidPlayMode.live)
        val aoe = world.aoeVisual
        if (aoe != null) {
            setVisible(aoeRing, true)
            setTransform(aoeRing, translation(aoe.x.toFloat(), 0.12f, aoe.z.toFloat()) * scaleMatrix(aoe.radius.toFloat(), 1f, aoe.radius.toFloat()))
        } else {
            setVisible(aoeRing, false)
        }
        val inwardYaw = RaidMath.entranceMarkerInwardYaw(
            world.startX, world.startZ, world.map.length, world.map.width,
        )
        setVisible(entranceMarker, true)
        setTransform(
            entranceMarker,
            translation(
                world.startX.toFloat(),
                RaidMath.entranceMarkerY.toFloat(),
                world.startZ.toFloat(),
            ) * rotationY((-inwardYaw).toFloat()),
        )
        hasAppliedInitialWorld = world.entities.isNotEmpty()
        updateCamera(state)
        updateNameplateShadows(state)
    }

    fun tap(x: Float, y: Float) {
        val state = latest ?: return
        val ray = screenRay(x, y, state) ?: return
        var bestId: String? = null
        var bestT = Float.POSITIVE_INFINITY
        for (entity in state.world.entities) {
            val t = hitEntity(ray, entity) ?: continue
            if (t < bestT) {
                bestT = t
                bestId = entity.id
            }
        }
        bestId?.let { onTapEntity?.invoke(it) }
    }

    override fun doFrame(frameTimeNanos: Long) {
        Choreographer.getInstance().postFrameCallback(this)
        val dt = if (lastFrameNanos == 0L) 0f else ((frameTimeNanos - lastFrameNanos) / 1e9f).coerceIn(0f, 0.1f)
        lastFrameNanos = frameTimeNanos
        try {
            animateCharacters(dt)
        } catch (t: Throwable) {
            if (!animationFailureLogged) {
                animationFailureLogged = true
                android.util.Log.w("RaidCharacters", "Character animation frame failed", t)
            }
        }
        val chain = swapChain ?: return
        if (!uiHelper.isReadyToRender) return
        if (renderer.beginFrame(chain, frameTimeNanos)) {
            renderer.render(view)
            renderer.endFrame()
        }
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        detach()
        entities.values.forEach { destroyVisual(it) }
        entities.clear()
        characters.destroy()
        gpuMeshes.forEach { mesh ->
            engine.destroyEntity(mesh.entity)
            engine.destroyVertexBuffer(mesh.vb)
            engine.destroyIndexBuffer(mesh.ib)
        }
        gpuMeshes.clear()
        // Includes instances that were created but never attached to a mesh.
        materialInstances.releaseAll { engine.destroyMaterialInstance(it) }
        hexTexture?.let { engine.destroyTexture(it) }
        brickTexture?.let { engine.destroyTexture(it) }
        entranceTexture?.let { engine.destroyTexture(it) }
        labelCache.values.forEach { engine.destroyTexture(it.first) }
        labelShadowCache.values.forEach { engine.destroyTexture(it) }
        if (::litColor.isInitialized) engine.destroyMaterial(litColor)
        if (::litTexture.isInitialized) engine.destroyMaterial(litTexture)
        if (::litTextureFade.isInitialized) engine.destroyMaterial(litTextureFade)
        if (::unlitBillboard.isInitialized) engine.destroyMaterial(unlitBillboard)
        if (::unlitColor.isInitialized) engine.destroyMaterial(unlitColor)
        engine.destroyCameraComponent(cameraEntity)
        EntityManager.get().destroy(cameraEntity)
        engine.destroyRenderer(renderer)
        engine.destroyView(view)
        engine.destroyScene(scene)
        engine.destroy()
    }

    private fun loadMaterials() {
        litColor = loadMaterial("materials/raidLitColor.filamat")
        litTexture = loadMaterial("materials/raidLitTexture.filamat")
        litTextureFade = loadMaterial("materials/raidLitTextureFade.filamat")
        unlitBillboard = loadMaterial("materials/raidUnlitBillboard.filamat")
        unlitColor = loadMaterial("materials/raidUnlitColor.filamat")
    }

    private fun loadMaterial(path: String): Material {
        val bytes = context.assets.open(path).use { it.readBytes() }
        val buffer = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        buffer.put(bytes)
        buffer.rewind()
        retainedBuffers += buffer
        return Material.Builder().payload(buffer, bytes.size).build(engine)
    }

    private fun addLights() {
        // Angle the key sun from south-west-above so vertical camera-facing sides of characters
        // (and south-facing mobs) get direct light instead of sitting in self-shadow.
        val sun = EntityManager.get().create()
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(1.0f, 0.97f, 0.92f)
            .intensity(64_000f)
            .direction(0.35f, -0.75f, 0.55f)
            .castShadows(false)
            .build(engine, sun)
        scene.addEntity(sun)

        // Opposite north-east-above fill so characters remain readable from any camera orbit angle.
        val fill = EntityManager.get().create()
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(0.80f, 0.85f, 0.95f)
            .intensity(32_000f)
            .direction(-0.55f, -0.55f, -0.60f)
            .castShadows(false)
            .build(engine, fill)
        scene.addEntity(fill)

        val ibl = IndirectLight.Builder()
            .irradiance(1, floatArrayOf(0.80f, 0.82f, 0.86f))
            .intensity(36_000f)
            .build(engine)
        scene.indirectLight = ibl
    }

    private fun rebuildMap(world: RaidWorld) {
        hasAppliedInitialWorld = false
        if (floorEntity != 0) {
            scene.removeEntity(floorEntity)
        }
        wallEntities.values.forEach { scene.removeEntity(it) }
        wallEntities.clear()
        mapLength = world.map.length
        mapWidth = world.map.width
        val floorRepeat = RaidMath.hexFloorRepeat(mapLength, mapWidth)
        val floorMat = materialInstances.track(litTexture.createInstance())
        hexTexture?.let { floorMat.setParameter("albedo", it, sampler) }
        floorMat.setParameter("roughness", 0.85f)
        floorMat.setParameter("uvScale", floorRepeat.first.toFloat(), floorRepeat.second.toFloat())
        floorEntity = addMesh(RaidMeshes.plane(mapLength.toFloat(), mapWidth.toFloat()), floorMat)
        setTransform(floorEntity, translation((mapLength / 2).toFloat(), 0f, (mapWidth / 2).toFloat()))

        val wallHeight = RaidMath.perimeterWallHeight.toFloat()
        addWall(RaidPerimeterWall.SOUTH, mapLength.toFloat() + 2f, wallHeight, 1f, mapLength, (mapLength / 2).toFloat(), -0.5f)
        addWall(RaidPerimeterWall.NORTH, mapLength.toFloat() + 2f, wallHeight, 1f, mapLength, (mapLength / 2).toFloat(), mapWidth.toFloat() + 0.5f)
        addWall(RaidPerimeterWall.WEST, 1f, wallHeight, mapWidth.toFloat() + 2f, mapWidth, -0.5f, (mapWidth / 2).toFloat())
        addWall(RaidPerimeterWall.EAST, 1f, wallHeight, mapWidth.toFloat() + 2f, mapWidth, mapLength.toFloat() + 0.5f, (mapWidth / 2).toFloat())
    }

    private fun addWall(
        wall: RaidPerimeterWall,
        width: Float,
        height: Float,
        depth: Float,
        wallLength: Double,
        x: Float,
        z: Float,
    ) {
        val repeat = RaidMath.brickWallRepeat(wallLength, height.toDouble())
        val opaque = materialInstances.track(litTexture.createInstance())
        brickTexture?.let { opaque.setParameter("albedo", it, sampler) }
        opaque.setParameter("roughness", 0.9f)
        opaque.setParameter("uvScale", repeat.first.toFloat(), repeat.second.toFloat())
        val fade = materialInstances.track(litTextureFade.createInstance())
        brickTexture?.let { fade.setParameter("albedo", it, sampler) }
        fade.setParameter("roughness", 0.9f)
        fade.setParameter("uvScale", repeat.first.toFloat(), repeat.second.toFloat())
        fade.setParameter("opacity", 1f)
        wallOpaqueInstances[wall] = opaque
        wallFadeInstances[wall] = fade
        val entity = addMesh(RaidMeshes.box(width, height, depth), opaque)
        setTransform(entity, translation(x, height / 2f, z))
        wallEntities[wall] = entity
    }

    private fun createEntity(entity: RaidEntity): EntityVisual {
        val mesh = meshFor(entity)
        val bodyInstance = materialInstances.track(litColor.createInstance())
        val frontInstance = materialInstances.track(litColor.createInstance())
        val renderable = addMesh(mesh, bodyInstance, if (mesh.frontIndexCount > 0) frontInstance else null)
        val labelInstance = materialInstances.track(unlitBillboard.createInstance())
        val label = addMesh(RaidMeshes.billboard(1f, 1f), labelInstance)
        val shadowInstance = materialInstances.track(unlitBillboard.createInstance())
        val shadow = addMesh(RaidMeshes.billboard(1f, 1f), shadowInstance)
        return EntityVisual(id = entity.id, body = renderable, label = label, bodyInstance = bodyInstance, frontInstance = frontInstance, labelInstance = labelInstance, meshKey = meshKey(entity), labelKey = "", shadow = shadow, shadowInstance = shadowInstance)
    }

    private fun updateEntity(
        visual: EntityVisual,
        entity: RaidEntity,
        world: RaidWorld,
        state: RaidUiState,
        now: Double,
    ) {
        val key = meshKey(entity)
        if (visual.meshKey != key) {
            scene.removeEntity(visual.body)
            val mesh = meshFor(entity)
            visual.body = addMesh(mesh, visual.bodyInstance, if (mesh.frontIndexCount > 0) visual.frontInstance else null)
            visual.meshKey = key
        }
        // rotationY maps local +X to (cos(yaw), 0, -sin(yaw)). Negate facing so
        // the yellow front lands on world (cos(facing), 0, +sin(facing)).
        val nowSec = System.nanoTime() / 1e9
        val tickInterval = 1.0 / world.tickHz.coerceAtLeast(1.0)
        val interpolate = state.mode == RaidPlayMode.live
        val isLocalLive = interpolate && entity.id == world.selfId
        val motion = if (isLocalLive) {
            localPredictor.ingestServer(entity.x, entity.z, entity.movementLocked, nowSec, tick = world.tick)
            localPredictor.currentMotion
        } else {
            motionSmoother.ingest(entity.id, entity.x, entity.z, entity.facing, nowSec, tickInterval, interpolate)
            motionSmoother.sample(
                entity.id, entity.x, entity.z, entity.animState, entity.isFallen, nowSec, tickInterval, interpolate,
                referenceSpeed = if (entity.kind == RaidEntityKind.mob) world.mobWalkSpeed else world.walkSpeed,
            )
        }
        visual.locomotion = motion.locomotion
        visual.locomotionSpeed = motion.speed
        val effectiveFacing = if (isLocalLive) localMoveProvider?.invoke()?.third ?: entity.facing else entity.facing
        val yaw = -effectiveFacing.toFloat()
        val root = translation(motion.x.toFloat(), entity.y.toFloat(), motion.z.toFloat()) * rotationY(yaw)
        val fallen = entity.isFallen && (entity.kind == RaidEntityKind.player || entity.kind == RaidEntityKind.mob || entity.kind == RaidEntityKind.corpse)
        val modeled = ensureCharacter(visual, entity, state)
        val character = visual.character
        val hasCharacter = modeled && character != null
        if (hasCharacter) {
            updateCharacter(visual, character!!, entity, world, state, root)
        }
        val showHeightRef = SHOW_SANDBOX_HEIGHT_REFERENCE &&
            state.mode == RaidPlayMode.sandbox &&
            hasCharacter &&
            !fallen &&
            (entity.kind == RaidEntityKind.player || entity.kind == RaidEntityKind.mob)
        if (showHeightRef) {
            visual.bodyInstance.setParameter("baseColor", 0.55f, 0.55f, 0.55f)
            visual.bodyInstance.setParameter("roughness", 0.85f)
            visual.bodyInstance.setParameter("metallic", 0.0f)
            visual.frontInstance.setParameter("baseColor", 0.55f, 0.55f, 0.55f)
            visual.frontInstance.setParameter("roughness", 0.85f)
            visual.frontInstance.setParameter("metallic", 0.0f)
        } else {
            val color = bodyColor(entity)
            visual.bodyInstance.setParameter("baseColor", color[0], color[1], color[2])
            visual.bodyInstance.setParameter("roughness", 0.55f)
            visual.bodyInstance.setParameter("metallic", 0.05f)
            visual.frontInstance.setParameter("baseColor", 1f, 0.92f, 0.15f)
            visual.frontInstance.setParameter("roughness", 0.4f)
            visual.frontInstance.setParameter("metallic", 0.0f)
        }
        val bodyPose = when {
            showHeightRef -> translation(0f, (entity.height / 2).toFloat(), entity.radius.toFloat() + SANDBOX_HEIGHT_REF_GAP)
            fallen -> translation(0f, entity.radius.toFloat(), 0f) * rotationZ((Math.PI / 2).toFloat())
            else -> translation(0f, (entity.height / 2).toFloat(), 0f)
        }
        setTransform(visual.body, root * bodyPose)

        val hideSelf = entity.kind == RaidEntityKind.player &&
            entity.id == world.selfId &&
            state.cameraMode == RaidCameraMode.firstPerson
        setVisible(visual.body, !hideSelf && (!hasCharacter || showHeightRef))
        if (!(modeled && character != null) && visual.wedge != 0) setVisible(visual.wedge, false)

        val flashing = world.isAttackFlashing(entity.id, now)
        val wrapLabel = wrapsNameplate(entity)
        val lineCount = if (wrapLabel) max(RaidMath.wrapNameplate(entity.label).size, 1) else 1
        val labelKey = buildString {
            if (flashing) append("flash:")
            if (wrapLabel) append("wrap:")
            append(entity.label)
        }
        if (visual.labelKey != labelKey) {
            val cached = labelCache.getOrPut(labelKey) {
                val bitmap = RaidTextures.nameplate(entity.label, flashing, wrapLabel)
                uploadBitmap(bitmap, mipmaps = false) to (bitmap.width.toFloat() / max(bitmap.height, 1))
            }
            visual.labelInstance.setParameter("albedo", cached.first, clampSampler)
            val aspect = cached.second
            visual.labelAspect = aspect
            visual.labelKey = labelKey
            val shadowKey = (if (wrapLabel) "wrap:" else "") + entity.label
            val shadowTexture = labelShadowCache.getOrPut(shadowKey) {
                uploadBitmap(RaidTextures.nameplate(entity.label, flashing = false, wrapLabel = wrapLabel, shadowOnly = true), mipmaps = false)
            }
            visual.shadowInstance.setParameter("albedo", shadowTexture, clampSampler)
        }
        val labelWorldHeight = LABEL_WORLD_HEIGHT * lineCount
        val labelY = if (fallen) {
            (entity.radius * 2).toFloat() + LABEL_CLEARANCE + labelWorldHeight / 2f
        } else {
            val shownHeight = if (modeled && visual.character != null) visual.characterHeight else entity.height.toFloat()
            shownHeight + LABEL_CLEARANCE + labelWorldHeight / 2f
        }
        val labelWorld = translation(motion.x.toFloat(), entity.y.toFloat() + labelY, motion.z.toFloat())
        setTransform(
            visual.label,
            labelWorld * billboardMatrix() * scaleMatrix(labelWorldHeight * visual.labelAspect, labelWorldHeight, 1f),
        )
        setVisible(visual.label, !hideSelf)
        visual.labelX = motion.x.toFloat()
        visual.labelY = entity.y.toFloat() + labelY
        visual.labelZ = motion.z.toFloat()
        visual.labelWorldHeight = labelWorldHeight
        visual.labelVisible = !hideSelf
        setVisible(visual.shadow, !hideSelf)
    }

    private fun meshFor(entity: RaidEntity): RaidMesh = when {
        entity.kind == RaidEntityKind.player || entity.isPlayerCorpse ->
            RaidMeshes.quarteredCylinder(entity.radius.toFloat(), entity.height.toFloat())
        entity.kind == RaidEntityKind.mob || entity.kind == RaidEntityKind.corpse ->
            RaidMeshes.quarteredCone(entity.radius.toFloat(), entity.height.toFloat())
        else -> RaidMeshes.box((entity.radius * 2).toFloat(), entity.height.toFloat(), (entity.radius * 2).toFloat())
    }

    private fun wrapsNameplate(entity: RaidEntity): Boolean =
        entity.kind == RaidEntityKind.mob ||
            entity.kind == RaidEntityKind.item ||
            (entity.kind == RaidEntityKind.corpse && !entity.isPlayerCorpse)

    private fun meshKey(entity: RaidEntity): String {
        val shape = when {
            entity.kind == RaidEntityKind.player || entity.isPlayerCorpse -> "cylinder"
            entity.kind == RaidEntityKind.mob || entity.kind == RaidEntityKind.corpse -> "cone"
            else -> "box"
        }
        return "$shape:${entity.radius}:${entity.height}"
    }

    private fun bodyColor(entity: RaidEntity): FloatArray {
        if (entity.isPetrified || entity.animState.name == "stone") return floatArrayOf(0.55f, 0.55f, 0.55f)
        if (entity.isDead) return floatArrayOf(0.25f, 0.25f, 0.25f)
        return when (entity.kind) {
            RaidEntityKind.player -> floatArrayOf(0.35f, 0.65f, 0.95f)
            RaidEntityKind.mob -> if (entity.isBoss) floatArrayOf(0.55f, 0.20f, 0.55f) else floatArrayOf(0.75f, 0.45f, 0.20f)
            RaidEntityKind.item -> when {
                itemLooksLike(entity, "coin") -> floatArrayOf(0.90f, 0.75f, 0.20f)
                itemLooksLike(entity, "fountain") -> floatArrayOf(0.30f, 0.55f, 0.85f)
                else -> floatArrayOf(0.60f, 0.60f, 0.60f)
            }
            RaidEntityKind.obstacle -> floatArrayOf(0.45f, 0.45f, 0.45f)
            RaidEntityKind.corpse -> floatArrayOf(0.35f, 0.22f, 0.18f)
        }
    }

    private fun itemLooksLike(entity: RaidEntity, token: String): Boolean {
        val keyword = entity.keyword?.trim()?.lowercase().orEmpty()
        if (keyword == token) return true
        return entity.label.lowercase().contains(token)
    }

    private fun firstPersonEyeHeight(player: RaidEntity): Double {
        val modelHeight = entities[player.id]?.characterHeight?.takeIf { it > 0f }?.toDouble()
        return RaidMath.firstPersonEyeHeight(modelHeight)
    }

    private fun updateTargetRing(state: RaidUiState, nowSec: Double, tickInterval: Double, interpolate: Boolean) {
        val targeted = state.world.targetedId?.let { state.world.entity(it) }
        if (targeted != null) {
            val motion = motionSmoother.sample(
                targeted.id, targeted.x, targeted.z, targeted.animState, targeted.isFallen,
                nowSec, tickInterval, interpolate = interpolate,
                referenceSpeed = if (targeted.kind == RaidEntityKind.mob) state.world.mobWalkSpeed else state.world.walkSpeed,
            )
            setVisible(targetRing, true)
            val scale = (max(targeted.radius, 1.0) + 0.6).toFloat()
            setTransform(targetRing, translation(motion.x.toFloat(), 0.08f, motion.z.toFloat()) * scaleMatrix(scale, 1f, scale))
        } else {
            setVisible(targetRing, false)
        }
    }

    private fun updateCamera(state: RaidUiState) {
        val player = state.world.selfPlayer ?: return
        val nowSec = System.nanoTime() / 1e9
        val tickInterval = 1.0 / state.world.tickHz.coerceAtLeast(1.0)
        val isLocalLive = state.mode == RaidPlayMode.live
        val pMotion = if (isLocalLive && localPredictor.isInitialized) {
            localPredictor.currentMotion
        } else {
            motionSmoother.sample(
                player.id, player.x, player.z, player.animState, player.isFallen,
                nowSec, tickInterval, interpolate = isLocalLive,
            )
        }
        val playerFacing = if (isLocalLive) localMoveProvider?.invoke()?.third ?: player.facing else player.facing
        applyProjection(state)
        val first = state.cameraMode == RaidCameraMode.firstPerson
        val transform: FloatArray
        val camX: Double
        val camZ: Double
        if (first) {
            val eyeHeight = firstPersonEyeHeight(player)
            val look = RaidMath.firstPersonLookTarget(
                pMotion.x, pMotion.z, playerFacing,
                state.firstPersonCamera.yaw,
                state.firstPersonCamera.pitch,
                eyeHeight = eyeHeight,
            )
            camX = pMotion.x
            camZ = pMotion.z
            transform = RaidMath.makeLevelCameraTransform(
                pMotion.x.toFloat(), eyeHeight.toFloat(), pMotion.z.toFloat(),
                look.first.toFloat(), look.second.toFloat(), look.third.toFloat(),
            )
        } else {
            val pose = RaidMath.thirdPersonCameraPose(
                pMotion.x, pMotion.z, playerFacing,
                state.thirdPersonCamera.yaw, state.thirdPersonCamera.pitch, state.thirdPersonCamera.zoom,
            )
            camX = pose.x
            camZ = pose.z
            transform = RaidMath.makeLevelCameraTransform(
                pose.x.toFloat(), pose.y.toFloat(), pose.z.toFloat(),
                pMotion.x.toFloat(), RaidMath.thirdPersonTargetY.toFloat(), pMotion.z.toFloat(),
            )
        }
        camera.setModelMatrix(transform)
        updateWallOcclusion(camX, camZ, pMotion.x, pMotion.z, first, state.world, transform[13].toDouble())
        lastCameraTransform = transform
    }

    private var lastCameraTransform: FloatArray = FloatArray(16) { if (it % 5 == 0) 1f else 0f }

    private fun applyProjection(state: RaidUiState? = latest) {
        val aspect = viewportWidth.toDouble() / viewportHeight.toDouble()
        val fov = if (state?.cameraMode == RaidCameraMode.firstPerson) {
            RaidMath.firstPersonHorizontalFOV(state.firstPersonCamera.zoom)
        } else {
            RaidMath.defaultThirdPersonHorizontalFOV
        }
        camera.setProjection(fov, aspect, 0.1, 2000.0, Camera.Fov.HORIZONTAL)
    }

    private fun updateWallOcclusion(
        cameraX: Double,
        cameraZ: Double,
        playerX: Double,
        playerZ: Double,
        firstPerson: Boolean,
        world: RaidWorld,
        cameraY: Double,
    ) {
        for (wall in RaidPerimeterWall.entries) {
            val entity = wallEntities[wall] ?: continue
            val fade = !firstPerson && RaidMath.perimeterWallOccludesPlayer(
                wall, cameraX, cameraZ, playerX, playerZ, world.map.length, world.map.width, cameraY = cameraY,
            )
            val instance = if (fade) wallFadeInstances[wall] else wallOpaqueInstances[wall]
            if (instance != null) {
                if (fade) instance.setParameter("opacity", RaidMath.occludingWallOpacity.toFloat())
                engine.renderableManager.setMaterialInstanceAt(
                    engine.renderableManager.getInstance(entity), 0, instance,
                )
            }
        }
    }

    private fun addMesh(mesh: RaidMesh, primary: MaterialInstance, secondary: MaterialInstance? = null): Int {
        val vertexCount = mesh.vertexCount
        val positions = floatBuffer(mesh.positions)
        val uvs = floatBuffer(mesh.uvs)
        val tangents = tangentQuats(mesh.normals)
        val vb = VertexBuffer.Builder()
            .bufferCount(3)
            .vertexCount(vertexCount)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 12)
            .attribute(VertexBuffer.VertexAttribute.TANGENTS, 1, VertexBuffer.AttributeType.FLOAT4, 0, 16)
            .attribute(VertexBuffer.VertexAttribute.UV0, 2, VertexBuffer.AttributeType.FLOAT2, 0, 8)
            .build(engine)
        vb.setBufferAt(engine, 0, positions)
        vb.setBufferAt(engine, 1, tangents)
        vb.setBufferAt(engine, 2, uvs)

        val useShort = mesh.indices.all { it <= 65535 }
        val ib = IndexBuffer.Builder()
            .indexCount(mesh.indices.size)
            .bufferType(if (useShort) IndexBuffer.Builder.IndexType.USHORT else IndexBuffer.Builder.IndexType.UINT)
            .build(engine)
        ib.setBuffer(engine, indexBuffer(mesh.indices, useShort))

        val entity = EntityManager.get().create()
        val primitiveCount = if (secondary != null && mesh.frontIndexCount > 0) 2 else 1
        val bodyCount = if (mesh.bodyIndexCount > 0) mesh.bodyIndexCount else mesh.indices.size
        val builder = RenderableManager.Builder(primitiveCount)
            .boundingBox(boundingBoxFor(mesh))
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vb, ib, 0, bodyCount)
            .material(0, primary)
            .castShadows(false)
            .receiveShadows(false)
            .culling(false)
        if (primitiveCount == 2 && secondary != null) {
            builder.geometry(1, RenderableManager.PrimitiveType.TRIANGLES, vb, ib, mesh.bodyIndexCount, mesh.frontIndexCount)
            builder.material(1, secondary)
        }
        builder.build(engine, entity)
        scene.addEntity(entity)
        gpuMeshes += GpuMesh(entity, vb, ib, listOfNotNull(primary, secondary))
        return entity
    }

    private fun tangentQuats(normals: FloatArray): ByteBuffer {
        val count = normals.size / 3
        val out = ByteBuffer.allocateDirect(count * 16).order(ByteOrder.nativeOrder())
        val floats = out.asFloatBuffer()
        for (i in 0 until count) {
            val nx = normals[i * 3]
            val ny = normals[i * 3 + 1]
            val nz = normals[i * 3 + 2]
            val q = quatFromNormal(nx, ny, nz)
            floats.put(q)
        }
        out.rewind()
        retainedBuffers += out
        return out
    }

    private fun quatFromNormal(nx: Float, ny: Float, nz: Float): FloatArray {
        var tx: Float
        var ty: Float
        var tz: Float
        if (kotlin.math.abs(ny) < 0.999f) {
            tx = nz; ty = 0f; tz = -nx
        } else {
            tx = 1f; ty = 0f; tz = 0f
        }
        val tLen = sqrt(tx * tx + ty * ty + tz * tz).coerceAtLeast(1e-6f)
        tx /= tLen; ty /= tLen; tz /= tLen
        val bx = ny * tz - nz * ty
        val by = nz * tx - nx * tz
        val bz = nx * ty - ny * tx
        // rotation matrix columns: tangent, bitangent, normal
        return quatFromBasis(tx, ty, tz, bx, by, bz, nx, ny, nz)
    }

    private fun quatFromBasis(
        tx: Float, ty: Float, tz: Float,
        bx: Float, by: Float, bz: Float,
        nx: Float, ny: Float, nz: Float,
    ): FloatArray {
        val trace = tx + by + nz
        val q = FloatArray(4)
        if (trace > 0f) {
            val s = sqrt(trace + 1f) * 2f
            q[3] = 0.25f * s
            q[0] = (bz - ny) / s
            q[1] = (nx - tz) / s
            q[2] = (ty - bx) / s
        } else if (tx > by && tx > nz) {
            val s = sqrt(1f + tx - by - nz) * 2f
            q[3] = (bz - ny) / s
            q[0] = 0.25f * s
            q[1] = (bx + ty) / s
            q[2] = (nx + tz) / s
        } else if (by > nz) {
            val s = sqrt(1f + by - tx - nz) * 2f
            q[3] = (nx - tz) / s
            q[0] = (bx + ty) / s
            q[1] = 0.25f * s
            q[2] = (ny + bz) / s
        } else {
            val s = sqrt(1f + nz - tx - by) * 2f
            q[3] = (ty - bx) / s
            q[0] = (nx + tz) / s
            q[1] = (ny + bz) / s
            q[2] = 0.25f * s
        }
        return q
    }

    private fun uploadBitmap(bitmap: Bitmap, mipmaps: Boolean): Texture {
        val source = if (bitmap.config == Bitmap.Config.ARGB_8888) {
            bitmap
        } else {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
        }
        val levels = if (mipmaps) mipLevelCount(source.width, source.height) else 1
        // DEFAULT is UPLOADABLE|SAMPLEABLE. generateMipmaps also needs GEN_MIPMAPPABLE,
        // and the GLES blit path needs COLOR_ATTACHMENT.
        val usage = if (mipmaps && levels > 1) {
            Texture.Usage.DEFAULT or Texture.Usage.COLOR_ATTACHMENT or Texture.Usage.GEN_MIPMAPPABLE
        } else {
            Texture.Usage.DEFAULT
        }
        val texture = Texture.Builder()
            .width(source.width)
            .height(source.height)
            .levels(levels)
            .sampler(Texture.Sampler.SAMPLER_2D)
            .format(Texture.InternalFormat.SRGB8_A8)
            .usage(usage)
            .build(engine)
        val buffer = ByteBuffer.allocateDirect(source.byteCount).order(ByteOrder.nativeOrder())
        source.copyPixelsToBuffer(buffer)
        buffer.rewind()
        retainedBuffers += buffer
        texture.setImage(
            engine, 0,
            Texture.PixelBufferDescriptor(buffer, Texture.Format.RGBA, Texture.Type.UBYTE),
        )
        if (mipmaps && levels > 1) texture.generateMipmaps(engine)
        if (source !== bitmap) source.recycle()
        return texture
    }

    private fun mipLevelCount(width: Int, height: Int): Int {
        var levels = 1
        var size = max(width, height)
        while (size > 1) {
            size /= 2
            levels++
        }
        return levels
    }

    private fun boundingBoxFor(mesh: RaidMesh): Box {
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        var i = 0
        while (i < mesh.positions.size) {
            val x = mesh.positions[i]
            val y = mesh.positions[i + 1]
            val z = mesh.positions[i + 2]
            if (x < minX) minX = x
            if (y < minY) minY = y
            if (z < minZ) minZ = z
            if (x > maxX) maxX = x
            if (y > maxY) maxY = y
            if (z > maxZ) maxZ = z
            i += 3
        }
        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f
        val cz = (minZ + maxZ) * 0.5f
        val hx = max((maxX - minX) * 0.5f, 0.01f)
        val hy = max((maxY - minY) * 0.5f, 0.01f)
        val hz = max((maxZ - minZ) * 0.5f, 0.01f)
        return Box(cx, cy, cz, hx, hy, hz)
    }

    private fun setTransform(entity: Int, matrix: FloatArray) {
        val tm = engine.transformManager
        tm.setTransform(tm.getInstance(entity), matrix)
    }

    private fun setVisible(entity: Int, visible: Boolean) {
        if (visible) scene.addEntity(entity) else scene.removeEntity(entity)
    }

    private fun destroyVisual(visual: EntityVisual) {
        scene.removeEntity(visual.body)
        scene.removeEntity(visual.label)
        if (visual.shadow != 0) scene.removeEntity(visual.shadow)
        if (visual.wedge != 0) scene.removeEntity(visual.wedge)
        visual.character?.let { characters.removeFromScene(scene, it) }
        visual.character = null
    }

    /** Loads the Mixamo model for this entity once; false means keep the primitive. */
    private fun ensureCharacter(visual: EntityVisual, entity: RaidEntity, state: RaidUiState): Boolean {
        val model = RaidCharacterModels.modelFor(entity, state.world, state.mode) ?: return false
        val existing = visual.character
        if (existing != null && existing.model != model) {
            val replacement = characters.createInstance(model)
            characters.removeFromScene(scene, existing)
            visual.character = replacement
            replacement?.let { characters.addToScene(scene, it) }
        }
        if (!visual.characterTried) {
            visual.characterTried = true
            visual.character = characters.createInstance(model)
            visual.character?.let { character ->
                characters.addToScene(scene, character)
                val wedgeInstance = materialInstances.track(unlitColor.createInstance())
                wedgeInstance.setParameter("baseColor", 1f, 0.92f, 0.15f, 1f)
                visual.wedge = addMesh(RaidMeshes.frontWedge((entity.radius * 1.35).toFloat()), wedgeInstance)
            }
        }
        return visual.character != null
    }

    private fun updateCharacter(
        visual: EntityVisual,
        character: RaidCharacterInstance,
        entity: RaidEntity,
        world: RaidWorld,
        state: RaidUiState,
        root: FloatArray,
    ) {
        val multiplier = if (entity.kind == RaidEntityKind.corpse && !entity.isPlayerCorpse) {
            bossMultipliers[entity.vnum ?: -1] ?: when {
                entity.isBoss || entity.vnum == 16004 -> 2f
                else -> 1f
            }
        } else {
            RaidCharacterModels.sizeMultiplier(entity)
        }
        if (entity.kind == RaidEntityKind.mob && entity.isBoss) {
            entity.vnum?.let { bossMultipliers[it] = multiplier }
        }
        visual.characterRoot = root
        visual.characterScale = RaidCharacterModels.scale(multiplier)
        visual.characterHeight = character.height * visual.characterScale
        placeCharacter(visual, character)

        val hideSelf = entity.kind == RaidEntityKind.player &&
            entity.id == world.selfId &&
            state.cameraMode == RaidCameraMode.firstPerson
        if (hideSelf) characters.removeFromScene(scene, character) else characters.addToScene(scene, character)
        setTransform(visual.wedge, root * translation(0f, 0.06f, 0f))
        setVisible(visual.wedge, !hideSelf && !entity.isFallen)

        // Locomotion & interpolated position are supplied by motionSmoother.

        val melee = world.meleeSerial[entity.id] ?: 0
        val cast = world.castSerial[entity.id] ?: 0
        val hp = entity.hp
        if (!visual.cuesSeeded) {
            visual.cuesSeeded = true
            if (entity.isFallen) {
                if (hasAppliedInitialWorld) {
                    visual.animator.startDeathFromBeginning()
                } else {
                    visual.animator.holdDeathEnd(Float.MAX_VALUE / 4f)
                }
            }
        } else {
            if (melee > visual.lastMelee) visual.animator.triggerMelee()
            if (cast > visual.lastCast) visual.animator.triggerCast()
            val prevHp = visual.lastHp
            if (hp != null && prevHp != null && hp < prevHp - 1e-9) visual.animator.triggerHit()
        }
        visual.lastMelee = melee
        visual.lastCast = cast
        if (hp != null) visual.lastHp = hp
        visual.animator.setDead(entity.isFallen)
    }

    private var animationFailureLogged = false

    private fun animateCharacters(dt: Float) {
        val state = latest ?: return
        val nowSec = System.nanoTime() / 1e9
        val tickInterval = 1.0 / state.world.tickHz.coerceAtLeast(1.0)
        val interpolate = state.mode == RaidPlayMode.live
        for (visual in entities.values) {
            val entity = state.world.entity(visual.id)
            val reference = if (entity?.kind == RaidEntityKind.mob) state.world.mobWalkSpeed else state.world.walkSpeed
            val sizeMultiplier = if (visual.characterScale > 0f) visual.characterScale / RaidCharacterModels.scale() else 1f
            if (interpolate && entity != null) {
                val isLocalLive = entity.id == state.world.selfId
                val localInput = if (isLocalLive) localMoveProvider?.invoke() else null
                val effectiveFacing = localInput?.third ?: entity.facing
                val motion = if (isLocalLive) {
                    localPredictor.step(
                        dt.toDouble(),
                        localInput?.first ?: 0.0,
                        localInput?.second ?: 0.0,
                        effectiveFacing,
                        entity.movementLocked,
                        state.world,
                        nowSec,
                    )
                } else {
                    motionSmoother.sample(
                        entity.id, entity.x, entity.z, entity.animState, entity.isFallen,
                        nowSec, tickInterval, interpolate = true, referenceSpeed = reference,
                    )
                }
                visual.locomotion = motion.locomotion
                visual.locomotionSpeed = motion.speed
                val root = translation(motion.x.toFloat(), entity.y.toFloat(), motion.z.toFloat()) * rotationY(-effectiveFacing.toFloat())
                visual.characterRoot = root
                visual.labelX = motion.x.toFloat()
                visual.labelZ = motion.z.toFloat()
                val character = visual.character
                if (character != null) {
                    placeCharacter(visual, character)
                    setTransform(visual.wedge, root * translation(0f, 0.06f, 0f))
                } else {
                    val fallen = entity.isFallen && (entity.kind == RaidEntityKind.player || entity.kind == RaidEntityKind.mob || entity.kind == RaidEntityKind.corpse)
                    val bodyPose = if (fallen) {
                        translation(0f, entity.radius.toFloat(), 0f) * rotationZ((Math.PI / 2).toFloat())
                    } else {
                        translation(0f, (entity.height / 2).toFloat(), 0f)
                    }
                    setTransform(visual.body, root * bodyPose)
                }
            }
            val character = visual.character ?: continue
            val pose = visual.animator.advance(
                dt, visual.locomotion, visual.locomotionSpeed,
                RaidGait.naturalWalkSpeed(character.model, sizeMultiplier), character::durationOf,
                naturalStrafeSpeed = RaidGait.naturalStrafeSpeed(character.model, sizeMultiplier),
            )
            character.apply(pose)
            val lift = RaidCharacterModels.deathLift(
                character.model, pose, character.durationOf(pose.clip), character.feetY,
            )
            if (lift != visual.deathLift) {
                visual.deathLift = lift
                placeCharacter(visual, character)
            }
        }
        if (interpolate) {
            updateTargetRing(state, nowSec, tickInterval, interpolate = true)
            updateCamera(state)
            val billboard = billboardMatrix()
            for (visual in entities.values) {
                if (!visual.labelVisible) continue
                val labelWorld = translation(visual.labelX, visual.labelY, visual.labelZ)
                setTransform(
                    visual.label,
                    labelWorld * billboard * scaleMatrix(visual.labelWorldHeight * visual.labelAspect, visual.labelWorldHeight, 1f),
                )
            }
            updateNameplateShadows(state)
        }
    }

    private val bossMultipliers = mutableMapOf<Int, Float>()
    /** True once a non-empty world frame has been applied; newly appearing corpses after that play their fall animation. */
    private var hasAppliedInitialWorld = false

    private fun placeCharacter(visual: EntityVisual, character: RaidCharacterInstance) {
        val scale = visual.characterScale
        // The model faces glTF +Z; the wedge faces local +X, so turn the model by +90 degrees.
        val local = rotationY((PI / 2).toFloat()) * scaleMatrix(scale, scale, scale) *
            translation(0f, -character.feetY + visual.deathLift, 0f)
        setTransform(character.root, visual.characterRoot * local)
    }

    /** Place each nameplate shadow about 2 screen pixels down and right of its text. */
    private fun updateNameplateShadows(state: RaidUiState) {
        if (viewportWidth <= 1) return
        val cam = lastCameraTransform
        val camX = cam[12]
        val camY = cam[13]
        val camZ = cam[14]
        val rightX = cam[0]; val rightY = cam[1]; val rightZ = cam[2]
        val upX = cam[4]; val upY = cam[5]; val upZ = cam[6]
        val fwdX = -cam[8]; val fwdY = -cam[9]; val fwdZ = -cam[10]
        val fov = if (state.cameraMode == RaidCameraMode.firstPerson) {
            RaidMath.firstPersonHorizontalFOV(state.firstPersonCamera.zoom)
        } else {
            RaidMath.defaultThirdPersonHorizontalFOV
        }
        val tanHalf = kotlin.math.tan(Math.toRadians(fov / 2.0)).toFloat()
        val billboard = billboardMatrix()
        for (visual in entities.values) {
            if (visual.shadow == 0 || !visual.labelVisible) continue
            val dx = visual.labelX - camX
            val dy = visual.labelY - camY
            val dz = visual.labelZ - camZ
            val depth = dx * fwdX + dy * fwdY + dz * fwdZ
            if (depth <= 0.01f) continue
            val worldPerPixel = 2f * depth * tanHalf / viewportWidth.toFloat()
            val offset = NAMEPLATE_SHADOW_PIXELS * worldPerPixel
            val sx = visual.labelX + rightX * offset - upX * offset + fwdX * offset * 0.05f
            val sy = visual.labelY + rightY * offset - upY * offset + fwdY * offset * 0.05f
            val sz = visual.labelZ + rightZ * offset - upZ * offset + fwdZ * offset * 0.05f
            val labelWorldHeight = visual.labelWorldHeight
            setTransform(
                visual.shadow,
                translation(sx, sy, sz) * billboard * scaleMatrix(labelWorldHeight * visual.labelAspect, labelWorldHeight, 1f),
            )
        }
    }

    private fun billboardMatrix(): FloatArray = RaidMath.makeBillboardMatrix(lastCameraTransform)

    private data class Ray(val ox: Float, val oy: Float, val oz: Float, val dx: Float, val dy: Float, val dz: Float)

    private fun screenRay(x: Float, y: Float, state: RaidUiState): Ray? {
        val player = state.world.selfPlayer ?: return null
        val ndcX = (2f * x / viewportWidth) - 1f
        val ndcY = 1f - (2f * y / viewportHeight)
        val cam = lastCameraTransform
        val originX: Float
        val originY: Float
        val originZ: Float
        if (state.cameraMode == RaidCameraMode.firstPerson) {
            originX = player.x.toFloat(); originY = firstPersonEyeHeight(player).toFloat(); originZ = player.z.toFloat()
        } else {
            val pose = RaidMath.thirdPersonCameraPose(
                player.x, player.z, player.facing,
                state.thirdPersonCamera.yaw, state.thirdPersonCamera.pitch, state.thirdPersonCamera.zoom,
            )
            originX = pose.x.toFloat(); originY = pose.y.toFloat(); originZ = pose.z.toFloat()
        }
        val fov = if (state.cameraMode == RaidCameraMode.firstPerson) {
            RaidMath.firstPersonHorizontalFOV(state.firstPersonCamera.zoom)
        } else RaidMath.defaultThirdPersonHorizontalFOV
        val aspect = viewportWidth.toFloat() / viewportHeight.toFloat()
        val tanHalf = kotlin.math.tan(Math.toRadians(fov / 2.0)).toFloat()
        val cx = ndcX * tanHalf
        val cy = ndcY * tanHalf / aspect
        val rightX = cam[0]; val rightY = cam[1]; val rightZ = cam[2]
        val upX = cam[4]; val upY = cam[5]; val upZ = cam[6]
        val fwdX = -cam[8]; val fwdY = -cam[9]; val fwdZ = -cam[10]
        var dx = fwdX + rightX * cx + upX * cy
        var dy = fwdY + rightY * cx + upY * cy
        var dz = fwdZ + rightZ * cx + upZ * cy
        val len = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-6f)
        dx /= len; dy /= len; dz /= len
        return Ray(originX, originY, originZ, dx, dy, dz)
    }

    private fun hitEntity(ray: Ray, entity: RaidEntity): Float? {
        val cy = if (entity.isFallen) entity.radius.toFloat() else (entity.height / 2).toFloat()
        val radius = max(entity.radius, entity.height / 2).toFloat() + 0.4f
        return raySphere(ray, entity.x.toFloat(), cy, entity.z.toFloat(), radius)
    }

    private fun raySphere(ray: Ray, cx: Float, cy: Float, cz: Float, radius: Float): Float? {
        val ox = ray.ox - cx
        val oy = ray.oy - cy
        val oz = ray.oz - cz
        val b = ox * ray.dx + oy * ray.dy + oz * ray.dz
        val c = ox * ox + oy * oy + oz * oz - radius * radius
        val disc = b * b - c
        if (disc < 0f) return null
        val t = -b - sqrt(disc)
        return if (t >= 0f) t else null
    }

    private fun floatBuffer(values: FloatArray): ByteBuffer {
        val buffer = ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder())
        buffer.asFloatBuffer().put(values)
        buffer.rewind()
        retainedBuffers += buffer
        return buffer
    }

    private fun indexBuffer(values: IntArray, shorts: Boolean): ByteBuffer {
        val buffer = if (shorts) {
            ByteBuffer.allocateDirect(values.size * 2).order(ByteOrder.nativeOrder()).also { buf ->
                val s = buf.asShortBuffer()
                values.forEach { s.put(it.toShort()) }
            }
        } else {
            ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).also { buf ->
                buf.asIntBuffer().put(values)
            }
        }
        buffer.rewind()
        retainedBuffers += buffer
        return buffer
    }

    private data class GpuMesh(
        val entity: Int,
        val vb: VertexBuffer,
        val ib: IndexBuffer,
        val instances: List<MaterialInstance>,
    )

    private class EntityVisual(
        val id: String,
        var body: Int,
        val label: Int,
        val shadow: Int = 0,
        val shadowInstance: MaterialInstance,
        val bodyInstance: MaterialInstance,
        val frontInstance: MaterialInstance,
        val labelInstance: MaterialInstance,
        var meshKey: String,
        var labelKey: String,
        var labelAspect: Float = 1f,
        var labelX: Float = 0f,
        var labelY: Float = 0f,
        var labelZ: Float = 0f,
        var labelWorldHeight: Float = 0f,
        var labelVisible: Boolean = false,
        var character: RaidCharacterInstance? = null,
        var characterTried: Boolean = false,
        var wedge: Int = 0,
        val animator: RaidCharacterAnimator = RaidCharacterAnimator(),
        var lastX: Double = Double.NaN,
        var lastZ: Double = Double.NaN,
        var lastSampleNanos: Long = 0L,
        var locomotion: RaidLocomotion = RaidLocomotion.still,
        var locomotionSpeed: Double = 0.0,
        var lastMoveNanos: Long = 0L,
        var lastMelee: Int = 0,
        var lastCast: Int = 0,
        var lastHp: Double? = null,
        var cuesSeeded: Boolean = false,
        var characterRoot: FloatArray = translation(0f, 0f, 0f),
        var characterScale: Float = 1f,
        var characterHeight: Float = 0f,
        var deathLift: Float = 0f,
    )
}

private fun translation(x: Float, y: Float, z: Float) = floatArrayOf(
    1f, 0f, 0f, 0f,
    0f, 1f, 0f, 0f,
    0f, 0f, 1f, 0f,
    x, y, z, 1f,
)

private fun scaleMatrix(x: Float, y: Float, z: Float) = floatArrayOf(
    x, 0f, 0f, 0f,
    0f, y, 0f, 0f,
    0f, 0f, z, 0f,
    0f, 0f, 0f, 1f,
)

private fun rotationY(radians: Float): FloatArray {
    val c = cos(radians)
    val s = sin(radians)
    return floatArrayOf(
        c, 0f, -s, 0f,
        0f, 1f, 0f, 0f,
        s, 0f, c, 0f,
        0f, 0f, 0f, 1f,
    )
}

private fun rotationZ(radians: Float): FloatArray {
    val c = cos(radians)
    val s = sin(radians)
    return floatArrayOf(
        c, s, 0f, 0f,
        -s, c, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f,
    )
}

private operator fun FloatArray.times(other: FloatArray): FloatArray {
    val out = FloatArray(16)
    for (col in 0 until 4) {
        for (row in 0 until 4) {
            out[col * 4 + row] =
                this[row] * other[col * 4] +
                this[4 + row] * other[col * 4 + 1] +
                this[8 + row] * other[col * 4 + 2] +
                this[12 + row] * other[col * 4 + 3]
        }
    }
    return out
}
