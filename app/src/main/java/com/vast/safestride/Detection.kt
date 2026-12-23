package com.vast.safestride

import kotlin.math.roundToInt

/** One detected object. Box coordinates are normalised 0..1 relative to the upright camera frame. */
data class Detection(
    val label: String,
    val confidence: Float,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val distanceM: Float? = null,   // estimated distance in metres (null if no estimate)
    val ttcS: Float? = null         // estimated time to collision in seconds (null if not approaching)
) {
    val centerX get() = (left + right) / 2f
    val width get() = right - left
    val height get() = bottom - top
    val area get() = width * height

    /** Where the object is relative to the user. */
    fun position(): String = when {
        centerX < 0.35f -> "on your left"
        centerX > 0.65f -> "on your right"
        else -> "ahead"
    }

    /** Closeness: uses estimated distance / time-to-collision when available, else falls back to box size. */
    fun isClose(): Boolean =
        if (distanceM != null) distanceM <= 2.5f || (ttcS ?: Float.MAX_VALUE) <= 2.5f
        else height >= 0.45f || area >= 0.20f

    /** Distance in walking steps for speech, or null if unknown. */
    fun distanceText(): String? = distanceM?.let {
        val steps = (it / 0.7f).roundToInt().coerceAtLeast(1)
        if (steps == 1) "about 1 step" else "about $steps steps"
    }
}

/** Names the app can talk about: the 80 YOLO classes plus what depth geometry can find on its own. */
object Labels {
        val COCO = listOf(
            "person", "bicycle", "car", "motorcycle", "airplane", "bus", "train", "truck", "boat",
            "traffic light", "fire hydrant", "stop sign", "parking meter", "bench", "bird", "cat",
            "dog", "horse", "sheep", "cow", "elephant", "bear", "zebra", "giraffe", "backpack",
            "umbrella", "handbag", "tie", "suitcase", "frisbee", "skis", "snowboard", "sports ball",
            "kite", "baseball bat", "baseball glove", "skateboard", "surfboard", "tennis racket",
            "bottle", "wine glass", "cup", "fork", "knife", "spoon", "bowl", "banana", "apple",
            "sandwich", "orange", "broccoli", "carrot", "hot dog", "pizza", "donut", "cake", "chair",
            "couch", "potted plant", "bed", "dining table", "toilet", "tv", "laptop", "mouse",
            "remote", "keyboard", "cell phone", "microwave", "oven", "toaster", "sink",
            "refrigerator", "book", "clock", "vase", "scissors", "teddy bear", "hair drier",
            "toothbrush"
        )
    val GEOMETRY = listOf("wall", "obstacle")
    val ALL get() = COCO + GEOMETRY
}
