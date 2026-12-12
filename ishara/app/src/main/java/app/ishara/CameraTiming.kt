package app.ishara

import kotlin.math.abs

/** Choose an advertised FPS range near the target, retaining low-light flexibility. */
internal fun chooseFpsRange(ranges: List<Pair<Int, Int>>, target: Int): Int? = ranges.indices
    .filter { ranges[it].second >= 15 && ranges[it].first > 0 && ranges[it].first <= ranges[it].second }
    .minWithOrNull(compareBy<Int>({ abs(ranges[it].second - target) }, { abs(ranges[it].first - 15) }))
