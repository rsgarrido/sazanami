package io.github.rsgarrido.sazanami.data

enum class PlaylistPickerSort(val storageValue: String) {
    RECENTLY_MODIFIED("recently_modified"),
    NAME_ASCENDING("name_ascending"),
    NAME_DESCENDING("name_descending");

    companion object {
        fun fromStorageValue(value: String?): PlaylistPickerSort =
            entries.firstOrNull { it.storageValue == value } ?: RECENTLY_MODIFIED
    }
}
