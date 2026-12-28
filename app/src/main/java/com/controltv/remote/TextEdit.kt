package com.controltv.remote

/** The smallest "delete N characters, then type this" that turns one text into another at its end. */
data class TextEdit(val deletions: Int, val insertion: String) {
    companion object {
        fun between(old: String, new: String): TextEdit {
            var same = old.commonPrefixWith(new).length
            if (same > 0 && old[same - 1].isHighSurrogate()) same-- // never split an emoji
            return TextEdit(old.codePointCount(same, old.length), new.substring(same))
        }
    }
}
