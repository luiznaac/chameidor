package dev.agner.chameidor.usecase.auth

import org.springframework.stereotype.Service

/**
 * The single authorization seam of the service. Today an opaque Bearer credential is
 * resolved against the `external_systems` registry — registered and active means the
 * whole surface is allowed, all-or-nothing. A future central authz provider plugs in
 * here without changing the wire.
 */
@Service
class AuthorizationService(
    private val externalSystems: IExternalSystemRepository,
) {

    /**
     * [caller] is the identity a request claims in the `X-External-System` header; it must
     * match the system the bearer credential resolves to when present. [target] is the
     * resource being accessed — opaque here for now, meaningful to the future provider.
     */
    suspend fun authorize(caller: String?, target: String, credential: String?): AuthorizationResult =
        if (credential.isNullOrBlank()) {
            AuthorizationResult.Unauthorized(AuthorizationResult.MISSING_CREDENTIAL)
        } else {
            authorizeBearer(caller, credential)
        }

    private suspend fun authorizeBearer(caller: String?, credential: String): AuthorizationResult =
        externalSystems.findByTokenHash(TokenHasher.sha256(credential))
            ?.resolve(caller)
            ?: AuthorizationResult.Unauthorized(AuthorizationResult.INVALID_CREDENTIAL)

    private fun ExternalSystem.resolve(claimed: String?): AuthorizationResult = when {
        claimed != null && claimed != name -> AuthorizationResult.Unauthorized(AuthorizationResult.INVALID_CREDENTIAL)
        !active -> AuthorizationResult.Forbidden(AuthorizationResult.INACTIVE_SYSTEM)
        else -> AuthorizationResult.Authorized(this)
    }
}
