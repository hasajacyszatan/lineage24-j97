package com.j97.booter.model

import com.j97.booter.core.Constants
import org.json.JSONObject
import java.util.Locale

data class AssetMeta(
    val filename: String,
    val offsetHex: String,
    val size: Long,
    val md5: String,
    val compatible: String? = null
) {
    val offset: Long
        get() = offsetHex.removePrefix("0x").removePrefix("0X").toLong(16)

    fun toJson(): JSONObject = JSONObject().apply {
        put("filename", filename)
        put("offset_hex", offsetHex)
        put("size", size)
        put("md5", md5)
        if (compatible != null) put("compatible", compatible)
    }

    companion object {
        fun fromJson(obj: JSONObject): AssetMeta = AssetMeta(
            filename = obj.getString("filename"),
            offsetHex = obj.getString("offset_hex"),
            size = obj.getLong("size"),
            md5 = obj.getString("md5"),
            compatible = if (obj.has("compatible") && !obj.isNull("compatible"))
                obj.getString("compatible") else null
        )

        fun hex(offset: Long): String = String.format(Locale.US, "0x%x", offset)
    }
}

data class PayloadMeta(
    val schemaVersion: Int,
    val id: String,
    val payloadFilename: String,
    val payloadMd5: String,
    val kernel: AssetMeta,
    val ramdisk: AssetMeta,
    val dtb: AssetMeta,
    val bootargs: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("schema_version", schemaVersion)
        put("id", id)
        put("payload_filename", payloadFilename)
        put("payload_md5", payloadMd5)
        put("kernel", kernel.toJson())
        put("ramdisk", ramdisk.toJson())
        put("dtb", dtb.toJson())
        put("bootargs", bootargs)
    }

    fun toJsonString(): String = toJson().toString(2)

    companion object {
        fun default(): PayloadMeta = PayloadMeta(
            schemaVersion = 1,
            id = Constants.DEFAULT_PAYLOAD_ID,
            payloadFilename = Constants.DEFAULT_PAYLOAD_NAME,
            payloadMd5 = Constants.DEFAULT_PAYLOAD_MD5,
            kernel = AssetMeta(
                filename = Constants.KERNEL_FILENAME,
                offsetHex = AssetMeta.hex(Constants.KERNEL_OFFSET),
                size = Constants.KERNEL_SIZE,
                md5 = Constants.KERNEL_MD5
            ),
            ramdisk = AssetMeta(
                filename = Constants.RAMDISK_FILENAME,
                offsetHex = AssetMeta.hex(Constants.RAMDISK_OFFSET),
                size = Constants.RAMDISK_SIZE,
                md5 = Constants.RAMDISK_MD5
            ),
            dtb = AssetMeta(
                filename = Constants.DTB_FILENAME,
                offsetHex = AssetMeta.hex(Constants.DTB_OFFSET),
                size = Constants.DTB_SIZE,
                md5 = Constants.DTB_MD5,
                compatible = Constants.DTB_EXPECTED_COMPATIBLE
            ),
            bootargs = Constants.DEFAULT_BOOTARGS
        )

        fun fromJson(text: String): PayloadMeta = fromJson(JSONObject(text))

        fun fromJson(obj: JSONObject): PayloadMeta {
            val schema = obj.optInt("schema_version", 1)
            require(schema == 1) { "Nieobsługiwana wersja meta.json: $schema" }
            return PayloadMeta(
                schemaVersion = schema,
                id = obj.getString("id"),
                payloadFilename = obj.optString("payload_filename", Constants.DEFAULT_PAYLOAD_NAME),
                payloadMd5 = obj.getString("payload_md5"),
                kernel = AssetMeta.fromJson(obj.getJSONObject("kernel")),
                ramdisk = AssetMeta.fromJson(obj.getJSONObject("ramdisk")),
                dtb = AssetMeta.fromJson(obj.getJSONObject("dtb")),
                bootargs = obj.optString("bootargs", Constants.DEFAULT_BOOTARGS)
            )
        }
    }
}
