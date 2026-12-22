plugins { base }

allprojects {
    group = "cn.artefact"
    version = "0.5.5-M4.5"
}
tasks.assemble { dependsOn(":core:jar") }
tasks.check { dependsOn(":core:check") }
