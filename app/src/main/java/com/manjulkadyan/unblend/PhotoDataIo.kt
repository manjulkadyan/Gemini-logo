package com.manjulkadyan.unblend

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.ext.SdkExtensions
import android.provider.MediaStore
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.exifinterface.media.ExifInterface
import com.manjulkadyan.unblend.core.PhotoData
import com.manjulkadyan.unblend.core.PngExif
import java.io.ByteArrayInputStream
import java.io.InputStream

/** Reads the location and camera data inside a photo file, on this phone. Never throws. */
object PhotoDataIo {
    fun read(resolver: ContentResolver, uri: Uri): PhotoData = runCatching {
        resolver.openInputStream(uri)?.use { input ->
            val exif = open(input.buffered())
            PhotoData.from(exif.latLong, exif::getAttribute)
        }
    }.getOrNull() ?: PhotoData()

    /**
     * Blanking the location in a PNG breaks the checksum of its Exif chunk, and ExifInterface then
     * drops every tag. So the chunk is taken out of a PNG here and read on its own.
     */
    private fun open(input: InputStream): ExifInterface {
        input.mark(PngExif.SIGNATURE_BYTES)
        val png = PngExif.isPng(input)
        input.reset()
        if (!png) return ExifInterface(input)
        val chunk = PngExif.read(input) ?: ByteArray(0)
        return ExifInterface(ByteArrayInputStream(EXIF_PREFIX + chunk), ExifInterface.STREAM_TYPE_EXIF_DATA_ONLY)
    }

    private val EXIF_PREFIX = "Exif\u0000\u0000".toByteArray(Charsets.US_ASCII)
}

/**
 * The photo picker, asking to keep the location in the photo. By default the picker blanks it.
 * Where this is supported the picker lets the person refuse, and no permission is needed.
 */
class PickPhotoWithLocation : ActivityResultContracts.PickVisualMedia() {

    override fun createIntent(context: Context, input: PickVisualMediaRequest): Intent {
        val intent = super.createIntent(context, input)
        if (intent.action == MediaStore.ACTION_PICK_IMAGES) intent.putExtra(EXTRA_REQUEST_LOCATION, true)
        return intent
    }

    companion object {
        /** MediaStore.EXTRA_REQUEST_LOCATION_METADATA_ACCESS, which SDK 35 does not have yet. */
        private const val EXTRA_REQUEST_LOCATION = "android.provider.extra.REQUEST_LOCATION_METADATA_ACCESS"
        private const val LOCATION_EXTENSION = 23

        fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            SdkExtensions.getExtensionVersion(Build.VERSION_CODES.TIRAMISU) >= LOCATION_EXTENSION
    }
}
