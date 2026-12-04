package ru.rockxi.fff.ui

// Reversed 30 fps landmarks from the TypeScript demo, rotated toward the bottom dock.
// Each row carries the opening extent followed by nine cross-section widths.
private val frames = arrayOf(
    floatArrayOf(0.00000f, 0.00000f, 0.00000f, 0.00000f, 0.00000f, 0.00000f, 0.00000f, 0.00000f, 0.00000f, 0.00000f),
    floatArrayOf(0.01789f, 0.00217f, 0.00108f, 0.00000f, 0.00000f, 0.00000f, 0.00000f, 0.00000f, 0.00000f, 0.00000f),
    floatArrayOf(0.05467f, 0.00780f, 0.00446f, 0.00223f, 0.00002f, 0.00000f, 0.00000f, 0.00000f, 0.00000f, 0.00000f),
    floatArrayOf(0.11531f, 0.03481f, 0.02143f, 0.01354f, 0.00680f, 0.00229f, 0.00002f, 0.00000f, 0.00000f, 0.00000f),
    floatArrayOf(0.19483f, 0.09223f, 0.05792f, 0.03650f, 0.02065f, 0.00927f, 0.00240f, 0.00003f, 0.00000f, 0.00000f),
    floatArrayOf(0.29324f, 0.16828f, 0.12520f, 0.08450f, 0.04837f, 0.02334f, 0.00511f, 0.00020f, 0.00000f, 0.00000f),
    floatArrayOf(0.39861f, 0.33972f, 0.26370f, 0.18878f, 0.12931f, 0.07760f, 0.03826f, 0.01006f, 0.00002f, 0.00000f),
    floatArrayOf(0.51392f, 0.51843f, 0.41446f, 0.30863f, 0.21722f, 0.13509f, 0.07026f, 0.02286f, 0.00038f, 0.03135f),
    floatArrayOf(0.62326f, 0.68754f, 0.56558f, 0.44193f, 0.32155f, 0.21216f, 0.12031f, 0.05054f, 0.00982f, 0.00000f),
    floatArrayOf(0.72863f, 0.83538f, 0.73510f, 0.62176f, 0.50311f, 0.38525f, 0.27581f, 0.18069f, 0.10746f, 0.05826f),
    floatArrayOf(0.82306f, 0.88929f, 0.86617f, 0.78731f, 0.69203f, 0.58972f, 0.48726f, 0.39049f, 0.30653f, 0.23684f),
    floatArrayOf(0.90060f, 0.98568f, 0.95110f, 0.90079f, 0.83718f, 0.76368f, 0.68591f, 0.60839f, 0.53583f, 0.46946f),
    floatArrayOf(0.95825f, 0.99900f, 0.98532f, 0.96136f, 0.92590f, 0.88321f, 0.83588f, 0.78632f, 0.73703f, 0.69132f),
    floatArrayOf(0.99105f, 0.99958f, 0.99556f, 0.98606f, 0.97097f, 0.95132f, 0.92885f, 0.90450f, 0.88014f, 0.85570f),
    floatArrayOf(1.00000f, 0.99998f, 0.99891f, 0.99669f, 0.99250f, 0.98725f, 0.98120f, 0.97479f, 0.96811f, 0.96078f),
    floatArrayOf(1.00000f, 1.00000f, 1.00000f, 1.00000f, 1.00000f, 1.00000f, 1.00000f, 1.00000f, 1.00000f, 1.00000f)
)

internal fun genieExtent(progress: Float, column: Int): Float {
    val frame = progress.coerceIn(0f, 1f) * frames.lastIndex
    val index = frame.toInt()
    val start = frames[index][column]
    return start + (frames[(index + 1).coerceAtMost(frames.lastIndex)][column] - start) * (frame - index)
}

internal fun genieSpread(progress: Float, position: Float): Float {
    val knot = position * 8
    val left = knot.toInt()
    val start = genieExtent(progress, left + 1)
    return start + (genieExtent(progress, (left + 2).coerceAtMost(9)) - start) * (knot - left)
}
