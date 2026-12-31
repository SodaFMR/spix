package es.vidaqr.freeflow.core

/**
 * Makers whose Android differs from Google's in what matters here: where the accessibility services are listed, and
 * whether the phone closes the apps that are not in use, and the bubble with them.
 */
enum class Brand {
    GOOGLE, SAMSUNG, XIAOMI, HONOR, OPPO, VIVO, MOTOROLA, OTHER;

    /** It does so unless the person changes a setting. */
    val closesApps get() = this == SAMSUNG || this == XIAOMI || this == HONOR || this == OPPO || this == VIVO

    companion object {
        private val NAMES = mapOf(
            "google" to GOOGLE,
            "samsung" to SAMSUNG,
            "xiaomi" to XIAOMI, "redmi" to XIAOMI, "poco" to XIAOMI,
            "honor" to HONOR, "huawei" to HONOR,
            "oppo" to OPPO, "realme" to OPPO, "oneplus" to OPPO,
            "vivo" to VIVO, "iqoo" to VIVO,
            "motorola" to MOTOROLA, "lenovo" to MOTOROLA,
        )

        /** From Build.MANUFACTURER and Build.BRAND. */
        fun of(manufacturer: String, brand: String): Brand =
            NAMES[manufacturer.trim().lowercase()] ?: NAMES[brand.trim().lowercase()] ?: OTHER
    }
}
