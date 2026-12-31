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
            // gltfio order: applyAnimation gets the current clip (alpha = 1); applyCrossFade gets
            // the previous clip (alpha = 0). blend runs 0 -> 1 toward the current clip.
            animator.applyAnimation(index, pose.time)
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
            val created = loader.createInstancedAsset(buffer, emptyArray<FilamentInstance>())
                ?: error("createInstancedAsset failed for ${model.assetPath}")
            resourceLoader?.loadResources(created)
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
            val instance = assetLoader?.createInstance(asset) ?: return null
            val result = RaidCharacterInstance(model, asset, instance)
            val animator = instance.animator
            for (i in 0 until animator.animationCount) {
                val name = animator.getAnimationName(i) ?: continue
                result.clipIndex[name] = i
                result.clipDuration[name] = animator.getAnimationDuration(i)
            }
            result.feetY = model.feetYMeters
            result.height = model.heightMeters
            brightenMaterials(instance)
            animator.applyAnimation(result.clipIndex["Idle"] ?: 0, 0f)
            animator.updateBoneMatrices()
            result
        } catch (t: Throwable) {
            Log.w(TAG, "Could not instance $model", t)
            null
        }
    }

    /**
     * The raid view renders with post-processing off, so there is no tone mapping or sRGB encode,
     * and the scene IBL has no reflection cubemap. The dark Mixamo albedo (metallic 0.5 on the
     * Paladin and generic NPC) came out nearly black. Make the characters dielectric and lift
     * their base color so the texture reads, without changing the scene lights.
     */
    private fun brightenMaterials(instance: FilamentInstance) {
        for (mi in instance.materialInstances) {
            try {
                if (mi.material.hasParameter("metallicFactor")) mi.setParameter("metallicFactor", 0f)
                if (mi.material.hasParameter("roughnessFactor")) mi.setParameter("roughnessFactor", 0.85f)
                if (mi.material.hasParameter("baseColorFactor")) {
                    mi.setParameter("baseColorFactor", COLOR_LIFT, COLOR_LIFT, COLOR_LIFT, 1f)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Could not adjust character material", t)
            }
        }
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
        /** Linear multiplier on the glTF base color; compensates for the missing tone mapping. */
        private const val COLOR_LIFT = 2.6f
    }
}
