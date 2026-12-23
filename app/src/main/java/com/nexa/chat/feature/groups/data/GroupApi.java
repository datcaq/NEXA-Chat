package com.nexa.chat.feature.groups.data;

import com.nexa.chat.feature.groups.model.GroupModels.*;
import retrofit2.Call;
import retrofit2.http.*;

public interface GroupApi {
  @GET("api/v1/groups")
  Call<Page<Summary>> groups(@Query("page") int page);

  @POST("api/v1/groups")
  Call<Created> create(@Header("Idempotency-Key") String key, @Body Create request);

  @GET("api/v1/groups/{id}")
  Call<Summary> details(@Path("id") String id);

  @GET("api/v1/groups/{id}/members")
  Call<Page<Member>> members(@Path("id") String id, @Query("page") int page);

  @GET("api/v1/groups/{id}/invitations")
  Call<Page<Invitation>> outgoing(@Path("id") String id, @Query("page") int page);

  @GET("api/v1/group-invitations")
  Call<Page<Invitation>> invitations(@Query("page") int page);

  @POST("api/v1/group-invitations/{id}/accept")
  Call<Invitation> accept(@Path("id") String id);

  @POST("api/v1/group-invitations/{id}/reject")
  Call<Invitation> reject(@Path("id") String id);

  @GET("api/v1/groups/{id}/membership-authority")
  Call<Authority> authority(@Path("id") String group);

  @GET("api/v1/groups/{id}/members/{target}/current-period")
  Call<Period> period(@Path("id") String group, @Path("target") String target);

  @POST("api/v1/groups/{id}/invitations")
  Call<java.util.List<Invitation>> invite(@Path("id") String group, @Body Invite request);

  @POST("api/v1/groups/{id}/membership-periods/{period}/leave")
  Call<Void> leave(@Path("id") String group, @Path("period") java.util.UUID period);

  @DELETE("api/v1/groups/{id}/members/{target}/periods/{period}")
  Call<Void> remove(@Path("id") String group, @Path("target") java.util.UUID target,
                    @Path("period") java.util.UUID period);

  @PUT("api/v1/groups/{id}/ownership/{operation}")
  Call<Void> transfer(@Path("id") String group, @Path("operation") java.util.UUID operation,
                      @Body Transfer transfer);
}
