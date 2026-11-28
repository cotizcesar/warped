package com.warped.data.remote.provider

/**
 * Non-2xx reply from a remote provider's REST call (model listing /
 * connection test). The message stays `HTTP <code>` for existing callers;
 * [code] lets the endpoint form explain the failure (bad key, wrong URL).
 */
class RemoteHttpException(val code: Int) : Exception("HTTP $code")
