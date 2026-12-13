// app (Android) と tool (PC 用のツール) の両方で使う、Android に依存しない共通部分
// (com.github.tand0.shogio.engin と com.github.tand0.shogio.util)
plugins {
    `java-library`
}
java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

dependencies {
    // 公開している API (メソッドの引数など) で使っているので api にする
    api(libs.annotations)
    api(libs.kotlin.stdlib)

    testImplementation(libs.junit)
}
