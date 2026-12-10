// Root build: modules apply the convention plugins from build-logic.

// Single local command that runs every non-instrumented CI check. Tasks are matched by name in
// every subproject that defines them (checkKotlinAbi only exists in :vault-sdk, for example).
val verifyLocalTaskNames = setOf(
    "assembleDebug",
    "assembleRelease",
    "testDebugUnitTest",
    "lint",
    "detektMain",
    "detektTest",
    "checkForbiddenDependencies",
    "checkR8TestRules",
    "checkNoInternetPermission",
    "checkNoQaPublication",
    "checkKotlinAbi",
)

tasks.register("verifyLocal") {
    group = "verification"
    description = "Runs every non-instrumented check of the CI."
    dependsOn(
        provider {
            subprojects.flatMap { sub ->
                verifyLocalTaskNames.filter { it in sub.tasks.names }.map { "${sub.path}:$it" }
            }
        },
    )
}
