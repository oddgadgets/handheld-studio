package dev.oddgadgets.handheldstudio

/**
 * Numbers read out of files and cartridges, in one place: little-endian (Game Boy, SNES, FAT, AVI, GIF) and
 * big-endian (3DS pictures, GameCube discs). Unsigned; the caller checks that the bytes are there.
 */
internal fun ByteArray.u8(at: Int) = this[at].toInt() and 0xFF
internal fun ByteArray.le16(at: Int) = u8(at) or (u8(at + 1) shl 8)
internal fun ByteArray.le32(at: Int) = le16(at) or (le16(at + 2) shl 16)
internal fun ByteArray.be16(at: Int) = (u8(at) shl 8) or u8(at + 1)
internal fun ByteArray.be32(at: Int) = (be16(at) shl 16) or be16(at + 2)
