package com.xbs.app.data.api

import com.xbs.app.data.api.dto.LoginReq
import com.xbs.app.data.api.dto.LoginResp
import com.xbs.app.data.api.dto.RegisterReq
import com.xbs.app.data.api.dto.UpdateProfileReq
import com.xbs.app.data.api.dto.UploadResp
import com.xbs.app.data.api.dto.UserDto
import okhttp3.MultipartBody
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Part

interface UserApi {
    @POST("users/register") suspend fun register(@Body req: RegisterReq): ApiResponse<UserDto>
    @POST("users/login") suspend fun login(@Body req: LoginReq): ApiResponse<LoginResp>
    @GET("users/me") suspend fun me(): ApiResponse<UserDto>
    @PUT("users/me") suspend fun updateMe(@Body req: UpdateProfileReq): ApiResponse<UserDto>

    @Multipart
    @POST("users/me/avatar")
    suspend fun uploadAvatar(@Part file: MultipartBody.Part): ApiResponse<UploadResp>
}
