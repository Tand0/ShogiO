plugins {
    java
}
java {
    // Gradle は JDK 21 で動くので、コンパイルと実行に使う JDK をここで指定する
    toolchain { languageVersion = JavaLanguageVersion.of(25) }
    sourceCompatibility = JavaVersion.VERSION_25
    targetCompatibility = JavaVersion.VERSION_25
}
// WSL で tool.jar を動かすために、実行に必要なライブラリを build/libs/lib にコピーする
// (core.jar も runtimeClasspath に入るので一緒にコピーされる。
//  TensorFlow Java には Windows 用のネイティブライブラリが無いので、A004DBSearch は WSL で動かす。
//  使い方は tool/src/run_search.sh を参照)
tasks.register<Copy>("copyRuntimeLibs") {
    description = "copyRuntimeLibs"
    dependsOn(tasks.named("jar"))
    from(configurations.runtimeClasspath)
    into(layout.buildDirectory.dir("libs/lib"))
}

// A004DBSearch などは子プロセスで gradlew.bat を呼ぶ。
// JAVA_HOME が無いと gradlew.bat が
// 「JAVA_HOME is not set and no 'java' command could be found in your PATH.」で止まるので、
// 実行に使う JDK の場所を JAVA_HOME として渡す
val toolJavaHome: Provider<String> = javaToolchains
    .launcherFor(java.toolchain)
    .map { it.metadata.installationPath.asFile.absolutePath }
    .orElse(providers.systemProperty("java.home"))
// Android Studio の「main() の実行」は、IDE の JDK (21) の java.exe を executable に直接指定する。
// クラスは JDK 25 でコンパイルするので、そのままだと UnsupportedClassVersionError で止まる。
// そこで実行の直前に、toolchain の JDK 25 の java に差し替える
val toolLauncher: Provider<JavaLauncher> = javaToolchains.launcherFor(java.toolchain)
tasks.withType<JavaExec>().configureEach {
    val javaHome = toolJavaHome
    val launcher = toolLauncher
    // javaLauncher は明示しておかないと、IDE が指定した executable (JDK 21) から決まってしまう
    javaLauncher.set(launcher)
    doFirst {
        val task = this as JavaExec
        task.environment("JAVA_HOME", javaHome.get())
        // executable と javaLauncher が違うと Gradle が止まるので、executable も合わせる
        task.executable(launcher.get().executablePath.asFile.absolutePath)
    }
}
tasks.withType<Test>().configureEach {
    val javaHome = toolJavaHome
    doFirst { (this as Test).environment("JAVA_HOME", javaHome.get()) }
}

dependencies {
    // Android に依存しない共通部分 (engin, util)。annotations と kotlin-stdlib も一緒に入る
    implementation(project(":core"))
    implementation(libs.tensorflow.core.platform)
    // GPU 版のネイティブライブラリ (Linux x86_64 用、約 430MB)。
    // run_search.sh が GPU を見つけた場合に使う (-Dorg.bytedeco.javacpp.platform.extension=-gpu)。
    // GPU が無い場合は、上の tensorflow-core-platform に入っている CPU 版を使う
    runtimeOnly(variantOf(libs.tensorflow.core.native) { classifier("linux-x86_64-gpu") })
    // Source: https://mvnrepository.com/artifact/org.xerial/sqlite-jdbc
    implementation(libs.sqlite.jdbc)
    // 対局の条件の一覧 (tool/tune.json) を読む
    implementation(libs.gson)
    testImplementation(libs.junit)


    // 7z (LZMA) の圧縮・解凍をサポートするために必須のライブラリ
    implementation(libs.commons.compress)
    implementation(libs.xz)
}

// ---------------------------------------------------------------- PlantUML
// 説明用の図 (doc/第二版/plantuml/*.puml) を画像にするための PlantUML (MIT ライセンス版)。
//   ./gradlew :tool:uml          … com.github.tand0.shogio.linux.Uml で doc/第二版/plantuml の .puml を PNG にする
//   ./gradlew :tool:uml -PumlDir=フォルダ … フォルダを変える
//   ./gradlew :tool:copyPlantUml … tool/build/plantuml/plantuml.jar に置く (java -jar plantuml.jar で直接使う場合)
val plantuml: Configuration = configurations.create("plantuml") {
    isTransitive = false
}
dependencies {
    implementation(libs.plantuml.mit)
    plantuml(libs.plantuml.mit)
}
tasks.register<Copy>("copyPlantUml") {
    description = "PlantUML の jar を tool/build/plantuml/plantuml.jar に置く"
    from(plantuml)
    into(layout.buildDirectory.dir("plantuml"))
    rename { "plantuml.jar" }
}
tasks.register<JavaExec>("uml") {
    description = "PlantUML の .puml を PNG にする (com.github.tand0.shogio.linux.Uml)"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.github.tand0.shogio.linux.Uml")
    jvmArgs("-Djava.awt.headless=true")
    val dir = providers.gradleProperty("umlDir")
        .orElse(rootProject.layout.projectDirectory.dir("doc/第二版/plantuml").asFile.absolutePath)
    argumentProviders.add(CommandLineArgumentProvider { listOf(dir.get()) })
}

// ---------------------------------------------------------------- A000All
// A000All は 10 時間以上かかる。実行中に core.jar / tool.jar を作り直すと、
// まだ読み込んでいないクラスが NoClassDefFoundError になって止まる。
// そこで、jar を build/runAll/lib にコピーしてから、そのコピーで実行する。
//   ./gradlew :tool:runAll              … 最初から
//   ./gradlew :tool:runAll -PallFrom=A003 … A003DBDivide から
val runAllLib = layout.buildDirectory.dir("runAll/lib")
val syncRunAllLib = tasks.register<Sync>("syncRunAllLib") {
    description = "A000All を実行するための jar を build/runAll/lib にコピーする"
    from(tasks.named("jar"))
    from(configurations.runtimeClasspath)
    into(runAllLib)
}
tasks.register<JavaExec>("runAll") {
    description = "jar をコピーしてから A000All を実行する (-PallFrom=A003 で途中から)"
    dependsOn(syncRunAllLib)
    classpath = files(runAllLib.map { it.asFileTree.matching { include("*.jar") } })
    mainClass.set("com.github.tand0.shogio.tool.A000All")
    workingDir = rootProject.projectDir
    val from = providers.gradleProperty("allFrom").orElse("")
    argumentProviders.add(CommandLineArgumentProvider { listOf(from.get()).filter { it.isNotEmpty() } })
}
