package com.controltv.remote.data

/** The parts of the remote, from top to bottom. */
enum class Section { PAD, KEYS, PLAYING, APPS }

/** Everything that can be a button in the remote's own grid. */
enum class GridKey { BACK, HOME, VOICE, TYPE, APPS, TOUCH, EXPAND, MORE, MENU, INPUTS, SLEEP, PHOTO, CARE, MUTE, PLAY, REWIND, FORWARD, OPTIONS }

/** Which hand holds the phone. One-handed, everything moves within reach of that thumb. */
enum class Hand { LEFT, BOTH, RIGHT }

/** How the pad reads a finger. */
enum class PadMode { BUTTONS, SWIPE, POINTER }

/** The remote as its owner arranged it. */
data class RemoteLayout(
    val sections: List<Section> = Section.entries,
    val hidden: Set<Section> = emptySet(),
    val keys: List<GridKey> = Default,
    val hand: Hand = Hand.BOTH,
) {
    val visible get() = sections.filter { it !in hidden }
    val spare get() = GridKey.entries.filter { it !in keys }

    fun encode() = listOf(sections.joinToString(",") { it.name }, hidden.joinToString(",") { it.name }, keys.joinToString(",") { it.name }, hand.name).joinToString("|")

    companion object {
        val Default = listOf(GridKey.BACK, GridKey.HOME, GridKey.VOICE, GridKey.TYPE, GridKey.APPS, GridKey.TOUCH, GridKey.EXPAND, GridKey.MORE)

        /** Survives what an older or newer version of the app wrote: unknown names are skipped, and no part goes missing. */
        fun decode(text: String?): RemoteLayout {
            val parts = text?.split("|")?.takeIf { it.size == 4 } ?: return RemoteLayout()
            val sections = parts[0].names<Section>()
            val keys = parts[2].names<GridKey>()
            return RemoteLayout(
                sections + Section.entries.filter { it !in sections },
                parts[1].names<Section>().toSet(),
                // Without this one, the rest could not be found again.
                if (GridKey.MORE in keys) keys else keys + GridKey.MORE,
                Hand.entries.firstOrNull { it.name == parts[3] } ?: Hand.BOTH,
            )
        }

        private inline fun <reified T : Enum<T>> String.names(): List<T> =
            split(",").mapNotNull { name -> enumValues<T>().firstOrNull { it.name == name } }.distinct()
    }
}
