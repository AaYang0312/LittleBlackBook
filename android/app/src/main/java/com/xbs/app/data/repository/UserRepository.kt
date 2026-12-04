package com.xbs.app.data.repository

import com.xbs.app.data.api.UserApi
import com.xbs.app.data.api.dataOrThrow
import com.xbs.app.data.api.dto.LoginReq
import com.xbs.app.data.api.dto.RegisterReq
import com.xbs.app.data.api.dto.UpdateProfileReq
import com.xbs.app.data.api.dto.UserDto
import com.xbs.app.data.local.TokenStore
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UserRepository @Inject constructor(
    private val api: UserApi,
    private val tokenStore: TokenStore,
) {
    suspend fun login(username: String, password: String): Result<Unit> = runCatching {
        val token = api.login(LoginReq(username, password)).dataOrThrow().token
        tokenStore.save(token)
    }

    suspend fun register(username: String, password: String, nickname: String): Result<Unit> = runCatching {
        api.register(RegisterReq(username, password, nickname)).dataOrThrow()
    }

    suspend fun me(): Result<UserDto> = runCatching { api.me().dataOrThrow() }

    suspend fun updateProfile(
        nickname: String? = null,
        bio: String? = null,
        avatarUrl: String? = null,
    ): Result<UserDto> = runCatching {
        api.updateMe(UpdateProfileReq(nickname = nickname, bio = bio, avatarUrl = avatarUrl)).dataOrThrow()
    }

    /** 上传头像文件到 MinIO，仅返回 URL；持久化需调用 updateProfile(avatarUrl = url)。 */
    suspend fun uploadAvatar(bytes: ByteArray, filename: String): Result<String> = runCatching {
        val body = bytes.toRequestBody("image/jpeg".toMediaType())
        val part = MultipartBody.Part.createFormData("file", filename, body)
        api.uploadAvatar(part).dataOrThrow().url
    }

    /** 上传头像并立即写入用户资料（POST /users/me/avatar -> PUT /users/me）。 */
    suspend fun uploadAndSaveAvatar(bytes: ByteArray, filename: String): Result<UserDto> = runCatching {
        val url = uploadAvatar(bytes, filename).getOrThrow()
        updateProfile(avatarUrl = url).getOrThrow()
    }

    suspend fun logout() = tokenStore.clear()
}
