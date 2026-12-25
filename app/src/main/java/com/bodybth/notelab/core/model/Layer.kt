package com.bodybth.notelab.core.model

data class Layer(
    val id: String,
    val pageId: String,
    val name: String = DEFAULT_LAYER_NAME,
    val isVisible: Boolean = true,
    val isLocked: Boolean = false,
    val opacity: Float = 1f,
    val orderIndex: Int = 0,
) {
    companion object {
        const val DEFAULT_LAYER_NAME = "Layer 1"
        const val DEFAULT_LAYER_ID_SUFFIX = "_default_layer"

        fun createDefault(pageId: String): Layer = Layer(
            id = "$pageId$DEFAULT_LAYER_ID_SUFFIX",
            pageId = pageId,
            name = DEFAULT_LAYER_NAME,
            isVisible = true,
            isLocked = false,
            opacity = 1f,
            orderIndex = 0,
        )
    }
}
