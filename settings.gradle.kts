pluginManagement {
  repositories {
    google {
      content {
        includeGroupByRegex("com\\.android.*")
        includeGroupByRegex("com\\.google.*")
        includeGroupByRegex("androidx.*")
      }
    }
    mavenCentral()
    gradlePluginPortal()
  }
}

// Plugin foojay toolchain dibuang di v2.3.0: build ini tidak meminta
// toolchain tertentu (CI memasang JDK sendiri), dan plugin itu membuat
// build lokal gagal saat portal plugin tidak terjangkau.

dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    google()
    mavenCentral()
  }
}

rootProject.name = "TermuxTube"

include(":app")
