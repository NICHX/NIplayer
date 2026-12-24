package com.nichx.niplayer.feature.home.imageviewer

/**
 * 图片查看请求的载体。
 *
 * 由文件浏览页（[com.nichx.niplayer.feature.home.library.StorageFileViewModel]）在用户
 * 点击图片文件时构造，经 [com.nichx.niplayer.common.request.ScreenRequestStore] 传递给
 * 图片查看页（[ImageViewerViewModel]）读取。
 *
 * 仅携带可序列化的基本类型（storageId / 目录路径 / 初始文件路径），不持有 Storage 实例
 * 或 StorageFile 对象——[ImageViewerViewModel] 读取后通过 [com.nichx.niplayer.storage
 * .StorageFactory] 重建 Storage 并重新列目录定位图片。
 *
 * 读取语义为 peek（不消费）：数据仅为三个基本类型（storageId/目录/文件路径），体积可忽略；
 * 每次都整份覆盖写入新值。保留最后一次请求可让因系统返回手势（predictive back）等原因被
 * 重建的 [ImageViewerViewModel] 仍能拿到请求，避免误报"无效的查看请求"。
 *
 * @param storageId 存储源 ID，用于重建 Storage
 * @param directoryPath 当前目录路径（根目录为空字符串），用于列出同目录下所有图片
 * @param initialFilePath 初始显示的图片文件路径
 */
data class ImageViewerRequest(
    val storageId: Int,
    val directoryPath: String,
    val initialFilePath: String,
)
