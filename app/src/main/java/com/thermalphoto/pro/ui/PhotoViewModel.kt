package com.thermalphoto.pro.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.thermalphoto.pro.imaging.HdPhotoProcessor
import com.thermalphoto.pro.model.PhotoPreset
import com.thermalphoto.pro.model.PhotoPrintSettings
import com.thermalphoto.pro.model.ProcessedPhotoResult
import com.thermalphoto.pro.printer.BlePhotoPrinterManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PhotoViewModel(application: Application) : AndroidViewModel(application) {

    val printerManager = BlePhotoPrinterManager(application.applicationContext)

    private val _settings = MutableStateFlow(PhotoPrintSettings())
    val settings: StateFlow<PhotoPrintSettings> = _settings.asStateFlow()

    private val _preview = MutableStateFlow<ProcessedPhotoResult?>(null)
    val preview: StateFlow<ProcessedPhotoResult?> = _preview.asStateFlow()

    private val _photoDimensions = MutableStateFlow<String?>(null)
    val photoDimensions: StateFlow<String?> = _photoDimensions.asStateFlow()

    private val _isProcessing = MutableStateFlow(false)
    val isProcessing: StateFlow<Boolean> = _isProcessing.asStateFlow()

    private val _errorBanner = MutableStateFlow<String?>(null)
    val errorBanner: StateFlow<String?> = _errorBanner.asStateFlow()

    private var sourceBitmap: Bitmap? = null
    private var processJob: Job? = null

    fun loadImage(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                _isProcessing.value = true
                val bmp = HdPhotoProcessor.decodeWithExif(getApplication(), uri)
                if (bmp == null) {
                    _errorBanner.value = "Could not open selected photo."
                    _isProcessing.value = false
                    return@launch
                }
                sourceBitmap = bmp
                _photoDimensions.value = "${bmp.width} × ${bmp.height} px"
                _errorBanner.value = null
                reprocess(immediate = true)
            } catch (e: Exception) {
                _errorBanner.value = "Photo load error: ${e.message}"
                _isProcessing.value = false
            }
        }
    }

    fun applyPreset(preset: PhotoPreset) {
        updateSettings(PhotoPrintSettings.fromPreset(preset, _settings.value))
    }

    fun updateSettings(newSettings: PhotoPrintSettings) {
        _settings.value = newSettings
        reprocess(immediate = false)
    }

    fun printCurrentPhoto() {
        val result = _preview.value ?: run {
            _errorBanner.value = "Pick a photo first."
            return
        }
        printerManager.printPhoto(result, _settings.value)
    }

    fun print4ModeComparison() {
        val bmp = sourceBitmap ?: run {
            _errorBanner.value = "Pick a photo first to test its 4 dither modes."
            return
        }
        viewModelScope.launch {
            _isProcessing.value = true
            val strip = withContext(Dispatchers.Default) {
                HdPhotoProcessor.buildComparisonStrip(bmp, _settings.value)
            }
            _isProcessing.value = false
            printerManager.printPhoto(strip, _settings.value)
        }
    }

    fun dismissError() {
        _errorBanner.value = null
    }

    private fun reprocess(immediate: Boolean) {
        val src = sourceBitmap ?: return
        processJob?.cancel()
        processJob = viewModelScope.launch {
            if (!immediate) delay(110L)
            _isProcessing.value = true
            val currentSettings = _settings.value
            val result = withContext(Dispatchers.Default) {
                HdPhotoProcessor.process(src, currentSettings)
            }
            _preview.value = result
            _isProcessing.value = false
        }
    }
}
