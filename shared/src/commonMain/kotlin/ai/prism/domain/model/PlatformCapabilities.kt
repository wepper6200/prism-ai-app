package ai.prism.domain.model

/** Возможности текущей платформы, от которых зависит интерфейс настроек. */
data class PlatformCapabilities(
    /** `android` или `desktop` — для выбора моделей каталога. */
    val platform: String = "desktop",
    /** Ассистент может работать с компьютером: файлы вне проекта, программы, сведения о системе (Desktop). */
    val supportsComputer: Boolean = false,
)
