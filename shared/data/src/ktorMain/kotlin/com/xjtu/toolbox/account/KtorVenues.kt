package com.xjtu.toolbox.account

import com.xjtu.toolbox.auth.casHeader
import com.xjtu.toolbox.venue.AppVenueSourceCore
import com.xjtu.toolbox.venue.VenueApiCore
import com.xjtu.toolbox.venue.VenueResponse
import com.xjtu.toolbox.venue.VenueSource
import io.ktor.http.HttpHeaders

internal fun KtorAccounts.venues(epoch: Long, decode: (ByteArray) -> String): VenueSource =
    AppVenueSourceCore(VenueApiCore(
        execute = { request ->
            withAccount(epoch) { owner ->
                val response = owner.venueRequest(request)
                VenueResponse(response.code, decode(response.content), response.casHeader(HttpHeaders.ContentType).orEmpty())
            }
        },
        // A write never retries in a new session. The account generation is checked by withAccount.
        loginEpoch = { AccountContext.switchEpoch },
        decodeGbk = decode,
    ))
