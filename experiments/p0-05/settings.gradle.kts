pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        // Resolve Android tools from Google and the network libraries from their published Maven repository.
        google { content { includeGroupByRegex("com\\.android(\\..*)?"); includeGroupByRegex("androidx(\\..*)?") } }
        mavenCentral()
    }
}

rootProject.name = "andhub_transport_lab"
