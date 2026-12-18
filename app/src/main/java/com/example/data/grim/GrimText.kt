package com.example.data.grim

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

// Kotlin's String.take counts UTF-16 code units. Cutting on a high surrogate
// stores a lone surrogate, and PRIV-02 export then refuses the record. Live
// replies and memories shorten to the last complete scalar instead.

internal fun String.grimTakeWellFormed(maxChars: Int): String {
    require(maxChars >= 0) { "maxChars" }
    if (length <= maxChars) return this
    var end = maxChars
    while (end > 0 && this[end - 1].isHighSurrogate()) end--
    return substring(0, end)
}

internal fun grimRequireWellFormed(text: String) {
    var index = 0
    while (index < text.length) {
        val c = text[index]
        if (c.isHighSurrogate()) {
            val next = index + 1
            if (next >= text.length || !text[next].isLowSurrogate()) {
                throw GrimActiveStorageException("Text contains an unpaired surrogate.")
            }
            index += 2
        } else if (c.isLowSurrogate()) {
            throw GrimActiveStorageException("Text contains an unpaired surrogate.")
        } else {
            index++
        }
    }
}

internal fun String.grimUtf8Bytes(): ByteArray {
    grimRequireWellFormed(this)
    try {
        val encoded = Charsets.UTF_8.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .encode(CharBuffer.wrap(this))
        val bytes = ByteArray(encoded.remaining())
        encoded.get(bytes)
        return bytes
    } catch (e: CharacterCodingException) {
        throw GrimActiveStorageException("Text is not valid Unicode.")
    }
}

internal fun ByteArray.grimUtf8String(): String {
    try {
        val value = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(this))
            .toString()
        grimRequireWellFormed(value)
        return value
    } catch (e: CharacterCodingException) {
        throw GrimActiveStorageException("Text is not valid Unicode.")
    } catch (e: GrimActiveStorageException) {
        throw e
    }
}
