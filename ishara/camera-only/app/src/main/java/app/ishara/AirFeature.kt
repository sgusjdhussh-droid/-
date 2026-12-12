package app.ishara

/**
 * Whether this build ships the accessibility air pointer. The store-scan-friendly build sets
 * this to false and drops the service from the manifest, so Play Protect has nothing to flag.
 */
internal object AirFeature {
    const val AVAILABLE = true
}
