rootProject.name = "Sentinel"

include(
    "sentinel-api",
    "sentinel-api-testkit",
    "sentinel-addon-totp",
    "sentinel-core",
    "sentinel-storage",
    "sentinel-messenger-discord",
    "sentinel-messenger-telegram",
    "sentinel-messenger-vk",
    "sentinel-velocity",
    "sentinel-paper",
)

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        maven("https://repo.papermc.io/repository/maven-public/")
        maven("https://maven.elytrium.net/repo/") {
            content { includeGroup("net.elytrium.limboapi") }
        }
        maven("https://repo.extendedclip.com/releases/") {
            content { includeGroup("me.clip") }
        }
    }
}
