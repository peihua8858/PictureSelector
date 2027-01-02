package com.peihua.simple

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import com.peihua.selector.selection.SelectedMediaStore
import com.peihua.selector.util.EmbeddedPhotoPickerCompat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import coil.compose.rememberAsyncImagePainter
import com.fz.common.collections.isNonEmpty
import com.fz.common.collections.toArrayList
import com.fz.common.file.cacheFile
import com.fz.common.file.copyToFile
import com.fz.common.file.createFileName
import com.fz.common.text.isNonEmpty
import com.fz.common.utils.getParcelableArrayListExtraCompat
import com.fz.common.utils.isTiramisu
import com.fz.common.utils.toString
import com.fz.imageloader.ImageLoader
import com.fz.imageloader.glide.ImageGlideFetcher
import com.fz.imageloader.widget.RatioImageView
import com.peihua.selector.result.PhotoCropVisualMediaRequestBuilder
import com.peihua.selector.result.PhotoVisualMediaRequestBuilder
import com.peihua.selector.result.SystemPhotoCropVisualMediaRequestBuilder
import com.peihua.selector.result.TakeCameraVisualMediaRequest
import com.peihua.selector.result.contract.CameraVisualMedia
import com.peihua.selector.result.contract.PhotoCropVisualMedia
import com.peihua.selector.result.contract.PhotoMultipleVisualMedia
import com.peihua.selector.result.contract.PhotoVisualMedia
import com.peihua.selector.result.contract.SytemPhotoCropVisualMedia
import com.peihua.selector.util.getClipDataUris
import com.peihua.simple.ui.theme.PictureSelectorTheme
import com.peihua.simple.ui.theme.Purple40
import com.peihua8858.permissions.compose.rememberPermissionsState
import id.zelory.compressor.createFile
import java.io.File

class MainActivity : ComponentActivity() {
    val outputUri by lazy { fileProvider }
    val cameraRequest by lazy {
        TakeCameraVisualMediaRequest(outputUri, PhotoVisualMedia.ImageAndVideo)
    }
    val multiSelectPhotoRequest by lazy {
        PhotoVisualMediaRequestBuilder(PhotoVisualMedia.ImageAndVideo)
            .setForceCustomUi(!isTiramisu)
            .setMaxItemCount(10)
            .setMediaType(PhotoVisualMedia.MultipleMimeType("image/jpeg", "image/png"))
            .setShowGif(false)
    }
    val singleSelectPhotoRequest by lazy {
        PhotoVisualMediaRequestBuilder(PhotoVisualMedia.ImageAndVideo)
            .setForceCustomUi(!isTiramisu)
            .setShowGif(false)
    }
    val cropPhotoRequest by lazy {
        val outputFile = "IMG_".createFile("jpg")
        val outputUri = Uri.fromFile(outputFile)
        PhotoCropVisualMediaRequestBuilder(selectUrisState.value.toArrayList(), outputUri)
            .withAspectRatio(1f, 1f)
            .build()
    }


    private val multipleImageContract = PhotoMultipleVisualMedia(MAX_MULTI_SELECT)

    val launchMultipleImage = registerForActivityResult(multipleImageContract) {
        Log.d("MainActivity", "launchMultipleImage>>>Uri=$it")
        if (it.isNonEmpty()) {
            applyPickerResult(it)
            multipleImageContract.lastMergeReport?.let { r ->
                if (r.duplicatesDropped > 0) {
                    Toast.makeText(
                        this,
                        getString(
                            R.string.merge_duplicates_dropped,
                            r.duplicatesDropped,
                            r.finalCount,
                            MAX_MULTI_SELECT
                        ),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            launchCrop.launch(cropPhotoRequest)
        }
    }

    private val selectedStore = SelectedMediaStore(MAX_MULTI_SELECT)

    private fun applyPickerResult(finalSelection: List<Uri>) {
        // 库内已完成判档/名额收紧/去重合并，这里收到的就是最终完整集合
        selectedStore.replaceAll(finalSelection)
        selectUrisState.value = selectedStore.uris
    }
    val launchImage = registerForActivityResult(PhotoVisualMedia()) {
        Log.d("MainActivity", "launchImage>>>Uri=$it")
        if (it != null) {
            selectedStore.replaceAll(listOf(it))
            selectUrisState.value = selectedStore.uris
            viewModel.state.postValue(it)
            launchCrop.launch(cropPhotoRequest)
        }
    }
    val launchCamera = registerForActivityResult(CameraVisualMedia()) {
        Log.d("MainActivity", "launchCamera>>>Uri=$it")
        if (it.resultCode == Activity.RESULT_OK) {
            val uri = it.data?.run {
                // Check both the data URI and ClipData since the GMS picker
                // only returns results through getClipDataUris()
                data ?: getClipDataUris().firstOrNull()
            } ?: outputUri
            Log.d("MainActivity", "launchCamera>>>Uri=$uri")
            selectedStore.replaceAll(listOf(uri))
            selectUrisState.value = selectedStore.uris
            viewModel.state.postValue(uri)
            launchCrop.launch(cropPhotoRequest)
        }
    }
    val selectUrisState = mutableStateOf<List<Uri>>(arrayListOf())
    val cropUrisState = mutableStateOf<List<Uri>>(arrayListOf())
    val launchCrop = registerForActivityResult(PhotoCropVisualMedia()) {
        if (it.isNonEmpty()) {
            Log.d("MainActivity->Crop", "launchCrop>>>Uri=${it}")
            cropUrisState.value = it
            return@registerForActivityResult
        }
    }
    val launchSystemCrop = registerForActivityResult(SytemPhotoCropVisualMedia()) {
        val uris =
            it.data?.getParcelableArrayListExtraCompat(MediaStore.EXTRA_OUTPUT, Uri::class.java)
        if (uris.isNonEmpty()) {
            Log.d("MainActivity->Crop", "launchSystemCrop>>>Uri=${uris}")
            cropUrisState.value = uris
            return@registerForActivityResult
        }
    }
    val viewModel by viewModels<ViewModelUri>()
    fun String.createFile(extension: String): File {
        val fileCache = createFileName(extension)
        val parentPath = cacheFile("files")
        return File(parentPath, fileCache)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ImageLoader.getInstance().createProcessor(ImageGlideFetcher())
        setContent { RootView() }
    }

    @Composable
    fun RootView() {
        PictureSelectorTheme {
            // A surface container using the 'background' color from the theme
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Purple40)
                    .padding(24.dp)
            ) {
                Column {
                    CustomImageViewWrapper()
//                    Greeting()
//                    MyComposeScreen()
                    ListViewComposable(selectUrisState.value)
                    CropListView(cropUrisState.value)
                }
            }
        }
    }

    fun Context.getRealPathFromURI(uri: Uri?): File? {
        if (uri == null) return null
        val column = arrayOf(MediaStore.Images.Media.DATA)
        val sel: String
        val cursor = try {
            val wholeID = DocumentsContract.getDocumentId(uri)
            val id = wholeID.split(":".toRegex()).dropLastWhile { it.isEmpty() }.toTypedArray()[1]
            // where id is equal to
            sel = MediaStore.Images.Media._ID + "=?"
            contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                column, sel, arrayOf(id), null
            )
        } catch (e: Throwable) {
            contentResolver.query(
                uri, column, null,
                null, null
            )
        }
        return cursor?.use {
            val columnIndex = cursor.getColumnIndex(column[0])
            cursor.moveToFirst()
            val filePath = cursor.getString(columnIndex)
            if (filePath.isNonEmpty()) {
                return File(filePath)
            }
            null
        }
    }

    private fun toSystemCropActivity(uri: Uri?) {
        if (uri == null) return
        val fis = contentResolver.openInputStream(uri)
        if (fis != null) {
            val file = createFile(this)
            if (!file.exists()) {
                file.parentFile?.mkdirs()
            }
            file.copyToFile(fis)
//            val file = getRealPathFromURI(uri) ?: return
            val mImageUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                /*7.0以上要通过FileProvider将File转化为Uri*/
                FileProvider.getUriForFile(this, "com.peihua.simple.PickerProvider", file)
            } else {
                /*7.0以下则直接使用Uri的fromFile方法将File转化为Uri*/
                Uri.fromFile(file)
            }
            val outputUri = contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                ContentValues()
            )
            launchSystemCrop.launch(
                SystemPhotoCropVisualMediaRequestBuilder(mImageUri, outputUri!!)
                    .setCircleCrop(true)
                    .setAspectY(1f)
                    .setAspectX(1f)
                    .setAutoCustomCorp(true)
                    .setOutputX(200f)
                    .setOutputY(200f)
                    .build()
            )
        }
    }

    @Composable
    fun MyComposeScreen() {
        Column {
            AndroidView(
                modifier = Modifier.size(100.dp),
                factory = { context ->
                    // Creates view
                    RatioImageView(context).apply {
                        viewModel.state.observe(this@MainActivity) {
                            setImageUrl(it)
                        }
                    }
                },
            )
//            Image(
//                painter = rememberAsyncImagePainter(uri),
//                contentDescription = null,
//                modifier = Modifier
//                    .fillMaxWidth()
//                    .aspectRatio(1f)
//            )
        }

    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    fun ListViewComposable(uris: List<Uri>?) {
        Column {
            Text(
                text = "选择图片列表（${uris?.size ?: 0}/$MAX_MULTI_SELECT，点头像右上角 × 删除）",
                color = Color.White,
                fontSize = 20.sp
            )
            FlowRow(
                modifier = Modifier.padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                uris?.forEach { uri ->
                    Box {
                        Image(
                            painter = rememberAsyncImagePainter(uri),
                            contentDescription = null,
                            modifier = Modifier
                                .size(100.dp)
                                .aspectRatio(1f)
                        )
                        Text(
                            text = "×",
                            color = Color.White,
                            fontSize = 22.sp,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(4.dp)
                                .background(Color(0x99000000), CircleShape)
                                .size(26.dp)
                                .clickable { removeSelected(uri) },
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }

    private fun removeSelected(uri: Uri) {
        selectedStore.remove(uri)
        selectUrisState.value = selectedStore.uris
        SelectedMediaStore.releaseReadPermissions(this, listOf(uri))
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    fun CropListView(uris: List<Uri>?) {
        Column {
            Text(text = "裁切图片列表", color = Color.White, fontSize = 20.sp)
            FlowRow(
                modifier = Modifier.padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                uris?.forEach {
                    Image(
                        painter = rememberAsyncImagePainter(it),
                        contentDescription = null,
                        modifier = Modifier
                            .size(100.dp)
                            .aspectRatio(1f)
                    )
                }
            }
        }
    }

    @Composable
    fun CustomImageViewWrapper() {
        val requestPermissions = rememberPermissionsState(
            Manifest.permission.CAMERA,
            onPermissionsResult = {
                if (it.allPermissionsGranted) {
                    launchCamera.launch(cameraRequest)
                }
            })
        Text(
            text = "打开相机",
            color = Color.White,
            fontSize = 20.sp,
            modifier = Modifier.clickable {
                if (requestPermissions.allPermissionsGranted) {
                    launchCamera.launch(cameraRequest)
                } else {
                    requestPermissions.launchMultiplePermissionRequest()
                }
            })
        Text(
            text = "单选相册",
            color = Color.White,
            fontSize = 20.sp,
            modifier = Modifier.clickable {
                launchImage.launch(singleSelectPhotoRequest.build())
            })
        val selectedCount = selectUrisState.value.size
        val remaining = MAX_MULTI_SELECT - selectedCount
        val pickerMode = if (EmbeddedPhotoPickerCompat.isAvailable()) "嵌入式·勾选回显" else "系统选择器·托盘合并"
        Text(
            text = if (selectedCount == 0) "多选相册（$pickerMode）" else "多选相册（$pickerMode，已选${selectedCount}，还可选$remaining）",
            color = Color.White,
            fontSize = 20.sp,
            modifier = Modifier.clickable {
                if (remaining <= 0) {
                    showToast("最多选择${MAX_MULTI_SELECT}张，请先删除部分图片")
                    return@clickable
                }
                launchMultipleImage.launch(
                    multiSelectPhotoRequest
                        .setSelectedUris(selectUrisState.value.toArrayList())
                        .build()
                )
            })
        Text(
            text = "多选相册（禁用一档·系统选择器对照）",
            color = Color.White,
            fontSize = 20.sp,
            modifier = Modifier.clickable {
                if (remaining <= 0) {
                    showToast("最多选择${MAX_MULTI_SELECT}张，请先删除部分图片")
                    return@clickable
                }
                // launch 内 createIntent 是同步执行，包一层开关即可影响本轮路由
                EmbeddedPhotoPickerCompat.setForceDisabled(true)
                try {
                    launchMultipleImage.launch(
                        multiSelectPhotoRequest
                            .setSelectedUris(selectUrisState.value.toArrayList())
                            .build()
                    )
                } finally {
                    EmbeddedPhotoPickerCompat.setForceDisabled(false)
                }
            })
        Text(
            text = "裁剪图片",
            color = Color.White,
            fontSize = 20.sp,
            modifier = Modifier.clickable {
                val outputFile = "IMG_".createFile("jpg")
                val outputUri = Uri.fromFile(outputFile)
                //content://media/external/images/1000000126
                if (selectUrisState.value.isEmpty()) {
                    showToast("请选择一致图片")
                    return@clickable
                }
                if (selectUrisState.value.isNonEmpty()) {
                    launchCrop.launch(cropPhotoRequest)
                }
            })
        Text(
            text = "系统裁剪图片",
            color = Color.White,
            fontSize = 20.sp,
            modifier = Modifier.clickable {
                //content://media/external/images/1000000126
                val imageUri = selectUrisState.value.firstOrNull()
                if (imageUri == null) {
                    showToast("请选择一致图片")
                    return@clickable
                }
                toSystemCropActivity(imageUri)
            })
    }

    @Composable
    fun Greeting() {
        AndroidView(
            factory = { context ->
                TextView(context).apply {
                    setTextColor(android.graphics.Color.WHITE)
                    textSize = 20f
                    viewModel.state.observe(this@MainActivity) {
                        text = it.toString("")
                    }
                }
            },
        )
    }

    @Preview(showBackground = true)
    @Composable
    fun GreetingPreview() {
        RootView()
    }

    fun showToast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val MAX_MULTI_SELECT = 10
    }
}


class ViewModelUri : ViewModel() {
    val state = MutableLiveData<Uri?>(null)
}