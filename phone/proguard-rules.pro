# Keep rules of the phone app. Empty on purpose: the skeleton has nothing that R8's defaults and the
# consumer rules of Hilt and AndroidX do not already cover. A rule is added with the class that needs it.

# The phone and watch exchange mirrored Gson DTOs with pinned wire names.
-keepattributes Signature,*Annotation*
-keep class com.sza.streamsplayer.domain.model.Wear* { *; }
-keep class com.sza.streamsplayer.data.exchange.WatchExchangeLeaveRequest { *; }
-keep class com.sza.streamsplayer.data.exchange.WatchExchangeLeaveAck { *; }

# Gson reflects on the pending descriptor fields and constructs the field adapter at runtime.
-keepclassmembers,allowobfuscation class com.sza.streamsplayer.data.broadcast.BroadcastDescriptorDto {
    @com.google.gson.annotations.JsonAdapter <fields>;
}
-keepclassmembers,allowobfuscation class com.sza.streamsplayer.data.broadcast.BroadcastPendingDto {
    @com.google.gson.annotations.SerializedName <fields>;
}
-keep,allowobfuscation class com.sza.streamsplayer.data.broadcast.BroadcastPendingDeserializer {
    public <init>();
}

# Channel actions retain a Gson snapshot in Fragment arguments across recreation.
-keep class com.sza.streamsplayer.data.local.db.StreamSourceEntity { *; }
