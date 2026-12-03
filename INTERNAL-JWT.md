# Hospital service authentication

Hospital accepts User-issued access tokens on its inbound routes and signs a separate service token for User's `GET /internal/users/{id}`. `ServiceClientConfig.userRestClient` adds `ServiceTokenInterceptor` when attachment is enabled. Each outbound request receives a freshly signed bearer; the inbound user token is never forwarded. A signing failure prevents the request from being sent. The JWKS client does not get this interceptor.

## Receiver contract

`InternalJwtTokenService.generateToken` signs RS256 with `typ=internal+jwt` and the active key ID. It emits `iss`, `sub` (equal to its configured issuer), `aud`, `iat`, `exp`, and a fresh UUID `jti`. User validates signature, identity, audience, type, and timing before granting `SERVICE_HOSPITAL`. A unique `jti` is an identifier, rather than replay protection.

The deployed contract uses the legacy issuer and subject `learning-service`, audience `user-service`, and the `LEARNING` public-key owner at `/api/v1/jwks/learning`. Preserve these values unless both signer and verifier are deliberately migrated. The inbound user-token verifier separately trusts `/api/v1/jwks/user`. See [User's internal verifier](../springboot-user-api/JWT.md#isolated-internal-authentication) and the [Hospital failure guide](docs/DEVELOPMENT.md#authentication-and-user-lookup-failures).

## Configuration

Follow the [shared setup](../README.md#getting-started) for Compose. It enables signing and attachment by default. Both flags default off in standalone application properties. Configure them together for live User lookup. When attachment is enabled without the signer, application startup fails.

| Variables | Purpose |
| --- | --- |
| `HOSPITAL_INTERNAL_JWT_ENABLED`, `USER_SERVICE_INTERNAL_JWT_ENABLED` | Enable the signer and attach its token to User requests |
| `HOSPITAL_INTERNAL_JWT_ISSUER`, `HOSPITAL_INTERNAL_JWT_AUDIENCE`, `HOSPITAL_INTERNAL_JWT_TTL` | Service identity, target audience, and lifetime (1–300 whole seconds) |
| `APP_SECURITY_SIGNING_KEYS_0_KID`, `APP_SECURITY_SIGNING_KEYS_0_PRIVATEKEYPATH`, `APP_SECURITY_SIGNING_KEYS_0_ACTIVE` | First Hospital signing entry |
| `HOSPITAL_SIGNING_KEYS_DIR` | Root Compose source directory for the individual Hospital key binds |
| `USER_SERVICE_BASE_URL`, `USER_SERVICE_GET_USER`, `USER_SERVICE_CONNECT_TIMEOUT`, `USER_SERVICE_READ_TIMEOUT` | User endpoint and client timeouts |

Use PKCS#8 RSA private PEM input of at least 2048 bits. Exactly one configured entry must be active. All configured files must be readable, including inactive files. Use contiguous indices and canonical `PRIVATEKEYPATH` spelling. Keys load at startup. Publish a new public key under `LEARNING` before activating its private counterpart and retain still-needed verification keys. Key material belongs in the configured file mounts. Inject host paths into an IDE run.

`InternalJwtTokenServiceTest` checks signing, key loading, rotation, configuration and claims using generated fixtures. `UserServiceClientTest` checks per-request attachment and signing failure behavior. User's `InternalJwtAuthenticationTest` validates the receiving security chain. See [development and tests](docs/DEVELOPMENT.md) for runtime verification limits.
