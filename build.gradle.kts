buildscript {
    repositories {
        mavenCentral()
    }
    dependencies {
        classpath("com.dynatrace.tools.android:gradle-plugin:8.+")
    }
}

plugins {
    id("com.android.application") version "8.5.2" apply false
    id("org.jetbrains.kotlin.android") version "2.0.20" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.20" apply false
}

// Dynatrace Mobile RUM agent (frontend "Mobile_dtctl_UI").
apply(plugin = "com.dynatrace.instrumentation")
configure<com.dynatrace.tools.android.dsl.DynatraceExtension> {
    configurations {
        create("sampleConfig") {
            autoStart {
                applicationId("d5bf3da2-280c-459a-90e3-51730e9f92da")
                beaconUrl("https://bf74590nny.bf-dev.dynatracelabs.com/mbeacon")
            }
            // Nothing is collected until MainActivity applies the user's privacy options.
            userOptIn(true)
            agentBehavior {
                startupLoadBalancing(true)
                startupWithGrailEnabled(true)
            }
            // Do not record this app's own HTTP calls: their URLs contain tenant and document IDs.
            webRequests {
                enabled(false)
                tracestateKeyPrefix("12775f9c-980df25b")
            }
        }
    }
}
