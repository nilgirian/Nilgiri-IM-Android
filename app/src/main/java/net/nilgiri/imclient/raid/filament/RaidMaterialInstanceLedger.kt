package net.nilgiri.imclient.raid.filament

/**
 * Material instances owned by the raid renderer.
 *
 * Some instances are created but never attached to a renderable: the yellow front
 * instance of a box (items and obstacles have no front quarter), and each wall's
 * fade instance until that wall starts fading. Filament refuses to destroy a
 * material while any of its instances are alive, so teardown must release every
 * instance created, not only the ones attached to meshes.
 */
class RaidMaterialInstanceLedger<T : Any> {
    private val instances = mutableListOf<T>()

    fun <R : T> track(instance: R): R {
        instances += instance
        return instance
    }

    /** Destroys each tracked instance once and forgets them. */
    fun releaseAll(destroy: (T) -> Unit) {
        val pending = instances.toList()
        instances.clear()
        pending.forEach(destroy)
    }

    val size: Int get() = instances.size
}
