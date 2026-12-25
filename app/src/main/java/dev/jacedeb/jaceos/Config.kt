package dev.jacedeb.jaceos

/** Where Jace is, and how this app signs in to it. */
object Config {
    const val JACE_URL = "https://jace.company"

    /**
     * The official "Jace OS" app on Jace, the same one the Jace OS desktop signs in with
     * (desktop/etc/jace-os/account.conf). It's public: PKCE means there is no secret.
     */
    const val CLIENT_ID = "b4b34522-20ac-4b34-a0dd-96050ece5b81"

    /**
     * Jace sends the sign-in back to a tiny server in this app on the phone itself, the same
     * loopback address Jace OS registered (RFC 8252 allows this on phones too). That page then
     * sends you back to the app at jaceos://signed-in.
     */
    const val REDIRECT_PORT = 47101
    const val REDIRECT_URI = "http://127.0.0.1:$REDIRECT_PORT/callback"
    const val RETURN_URI = "jaceos://signed-in"

    const val SCOPE = "profile email"

    /** Jace's apps are published as GitHub releases here. */
    const val GITHUB_OWNER = "okjace"

    const val USER_AGENT = "JaceOS-Android/${BuildConfig.VERSION_NAME}"
}
