package net.nilgiri.imclient.raid.filament

import android.content.Context
import android.util.Log
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Scene
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.FilamentInstance
import com.google.android.filament.gltfio.Gltfio
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider
import net.nilgiri.imclient.raid.RaidCharacterModel
import net.nilgiri.imclient.raid.RaidClipPose
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One on-screen copy of a Mixamo character. */
class RaidCharacterInstance(
    val model: RaidCharacterModel,
    val asset: FilamentAsset,
    val instance: FilamentInstance,
) {
    val root: Int get() = instance.root
    val entities: IntArray get() = instance.entities
    val clipIndex = mutableMapOf<String, Int>()
    val clipDuration = mutableMapOf<String, Float>()
    /** Model-space bounds of the bind pose: minY (feet) and height. */
    var feetY = 0f
    var height = 1.7f
    var inScene = false

    fun durationOf(clip: String): Float = clipDuration[clip] ?: 1f

    fun apply(pose: RaidClipPose) {
        val animator = instance.animator
        val count = animator.animationCount
        val index = clipIndex[pose.clip] ?: return
        if (index < 0 || index >= count) return
        val prev = pose.previousClip?.let { clipIndex[it] }?.takeIf { it in 0 until count }
        try {
            // gltfio wraps animation time modulo duration; keep non-looping clips just shy of
            // duration so Death holds its final prone frame instead of wrapping back to t = 0.
            val duration = clipDuration[pose.clip] ?: 0f
            val sampleTime = if (!pose.action.loop && duration > 0f && pose.time >= duration) {
                (duration - 1e-3f).coerceAtLeast(0f)
            } else {
                pose.time
            }
            // gltfio order: applyAnimation gets the current clip (alpha = 1); applyCrossFade gets
            // the previous clip (alpha = 0). blend runs 0 -> 1 toward the current clip.
            animator.applyAnimation(index, sampleTime)
            if (prev != null && pose.blend < 1f) {
                animator.applyCrossFade(prev, pose.previousTime, pose.blend)
            }
            animator.updateBoneMatrices()
        } catch (t: Throwable) {
            Log.w("RaidCharacters", "Animation update failed for $model", t)
        }
    }
}

/**
 * Loads the Mixamo GLBs with gltfio and hands out one [FilamentInstance] per character.
 * Any failure leaves [available] false for that model so the renderer keeps the cylinder/cone.
 */
class RaidCharacterLibrary(private val context: Context, private val engine: Engine) {
    private var materials: UbershaderProvider? = null
    private var assetLoader: AssetLoader? = null
    private var resourceLoader: ResourceLoader? = null
    private val assets = mutableMapOf<RaidCharacterModel, FilamentAsset>()
    private val spareInstances = mutableMapOf<RaidCharacterModel, FilamentInstance>()
    private val failed = mutableSetOf<RaidCharacterModel>()
    private val buffers = mutableListOf<ByteBuffer>()
    private var initialized = false

    private fun ensureInit(): Boolean {
        if (initialized) return assetLoader != null
        initialized = true
        return try {
            Gltfio.init()
            val provider = UbershaderProvider(engine)
            materials = provider
            assetLoader = AssetLoader(engine, provider, EntityManager.get())
            resourceLoader = ResourceLoader(engine, true)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "gltfio unavailable; keeping primitive characters", t)
            false
        }
    }

    private fun asset(model: RaidCharacterModel): FilamentAsset? {
        assets[model]?.let { return it }
        if (model in failed || !ensureInit()) return null
        return try {
            val bytes = context.assets.open(model.assetPath).use { it.readBytes() }
            val buffer = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
            buffer.put(bytes)
            buffer.rewind()
            buffers += buffer
            val loader = assetLoader ?: error("no asset loader")
            // Allocate 1 initial instance before loadResources(): gltfio only registers
            // texture bindings (baseColorMap, normalMap, specularMap) when material
            // instances are created. With 0 instances, asset.mTextures stays empty,
            // loadResources() decodes 0 textures, and later createInstance() calls
            // render pure black.
            val initial = arrayOfNulls<FilamentInstance>(1)
            val created = loader.createInstancedAsset(buffer, initial)
                ?: error("createInstancedAsset failed for ${model.assetPath}")
            resourceLoader?.loadResources(created)
            initial[0]?.let { first ->
                spareInstances[model] = first
                logTexturesOnce(model, first)
            }
            assets[model] = created
            created
        } catch (t: Throwable) {
            Log.w(TAG, "Could not load ${model.assetPath}; keeping primitive character", t)
            failed += model
            null
        }
    }

    fun createInstance(model: RaidCharacterModel): RaidCharacterInstance? {
        val asset = asset(model) ?: return null
        return try {
            val instance = spareInstances.remove(model)
                ?: assetLoader?.createInstance(asset)
                ?: return null
            val result = RaidCharacterInstance(model, asset, instance)
            val animator = instance.animator
            for (i in 0 until animator.animationCount) {
                val name = animator.getAnimationName(i) ?: continue
                result.clipIndex[name] = i
                result.clipDuration[name] = animator.getAnimationDuration(i)
            }
            result.feetY = model.feetYMeters
            result.height = model.heightMeters
            tuneMaterials(instance)
            disableCulling(instance)
            animator.applyAnimation(result.clipIndex["Idle"] ?: 0, 0f)
            animator.updateBoneMatrices()
            result
        } catch (t: Throwable) {
            Log.w(TAG, "Could not instance $model", t)
            null
        }
    }

    /**
     * The raid scene's IndirectLight uses SH diffuse irradiance with no reflection cubemap,
     * so metallic materials reflect black. Make the Mixamo character materials dielectric so
     * their diffuse textures keep full reflectance under the scene's sun, fill, and IBL.
     */
    /**
     * Mixamo skinned meshes sit under an Armature scaled by 0.01, so gltfio's renderable AABB is
     * 100x too small and sits near the feet (y ≈ 0). In 1st-person at melee range, y = 0 drops
     * below the bottom frustum plane and Filament culls the entire NPC. Animated poses (death,
     * melee) also move vertices outside the bind-pose AABB. Disable frustum culling for character
     * renderables so nearby and animated characters never pop out.
     */
    private fun disableCulling(instance: FilamentInstance) {
        val rm = engine.renderableManager
        for (entity in instance.entities) {
            val ri = rm.getInstance(entity)
            if (ri != 0) rm.setCulling(ri, false)
        }
    }

    private fun tuneMaterials(instance: FilamentInstance) {
        for (mi in instance.materialInstances) {
            try {
                if (mi.material.hasParameter("metallicFactor")) mi.setParameter("metallicFactor", 0f)
            } catch (t: Throwable) {
                Log.w(TAG, "Could not adjust character material", t)
            }
        }
    }

    private fun logTexturesOnce(model: RaidCharacterModel, instance: FilamentInstance) {
        val summary = instance.materialInstances.joinToString { mi ->
            val mat = mi.material
            "mat=${mat.name}(baseColorMap=${mat.hasParameter("baseColorMap")},normalMap=${mat.hasParameter("normalMap")})"
        }
        Log.i(TAG, "Loaded $model: ${instance.materialInstances.size} material(s) [$summary]")
    }

    fun addToScene(scene: Scene, character: RaidCharacterInstance) {
        if (character.inScene) return
        scene.addEntities(character.entities)
        character.inScene = true
    }

    fun removeFromScene(scene: Scene, character: RaidCharacterInstance) {
        if (!character.inScene) return
        for (e in character.entities) scene.removeEntity(e)
        character.inScene = false
    }

    fun destroy() {
        val loader = assetLoader
        if (loader != null) {
            assets.values.forEach { loader.destroyAsset(it) }
        }
        assets.clear()
        spareInstances.clear()
        resourceLoader?.destroy()
        assetLoader?.destroy()
        materials?.destroy()
        resourceLoader = null
        assetLoader = null
        materials = null
        buffers.clear()
    }

    companion object {
        private const val TAG = "RaidCharacters"
    }
}
