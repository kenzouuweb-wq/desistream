// Use an integer for version numbers
version = 2

cloudstream {
    description = "PimpBunny (pimpbunny.com) - video catalog and streams"
    authors = listOf("desistream")

    /**
    * Status int as one of the following:
    * 0: Down
    * 1: Ok
    * 2: Slow
    * 3: Beta-only
    **/
    status = 1

    tvTypes = listOf("NSFW")

    requiresResources = false
    language = "en"

    iconUrl = "https://pimpbunny.com/favicon.ico"
}
