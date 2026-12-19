# 第三方组件与许可

轻存的[非商业使用许可](LICENSE)只约束作者有权许可的内容。下列组件保留原作者的权利和原有许可。版本以轻存 3.0.10 公开工程的构建配置和 Gradle 解析结果为准。

## 应用运行时

| 组件 | 版本 | 许可 |
| --- | --- | --- |
| [AndroidX WebKit](https://developer.android.com/jetpack/androidx/releases/webkit#1.14.0) | androidx.webkit:webkit:1.14.0 | [Apache-2.0](licenses/Apache-2.0.txt) |
| [AndroidX 注解库](https://developer.android.com/jetpack/androidx/releases/annotation) | annotation / annotation-jvm 1.8.1、annotation-experimental 1.4.1 | Apache-2.0 |
| [AndroidX Core](https://developer.android.com/jetpack/androidx/releases/core)、VersionedParcelable 和 Collection | core 1.1.0、versionedparcelable 1.1.0、collection 1.0.0 | Apache-2.0 |
| [AndroidX Lifecycle](https://developer.android.com/jetpack/androidx/releases/lifecycle) 和 Arch Core | lifecycle-runtime、lifecycle-common、core-common 2.0.0 | Apache-2.0 |
| [JSpecify](https://github.com/jspecify/jspecify) | org.jspecify:jspecify:1.0.0 | Apache-2.0 |
| [Kotlin 标准库](https://github.com/JetBrains/kotlin/tree/v2.2.10/libraries/stdlib) | org.jetbrains.kotlin:kotlin-stdlib:2.2.10 | [Apache-2.0](licenses/Apache-2.0.txt)，部分代码另有说明 |
| [JetBrains Java Annotations](https://repo.maven.apache.org/maven2/org/jetbrains/annotations/13.0/annotations-13.0.pom) | org.jetbrains:annotations:13.0 | Apache-2.0 |

Kotlin 标准库由 Android 构建插件自动引入，注解库为传递依赖。依据 [Kotlin 2.2.10 的授权清单](https://github.com/JetBrains/kotlin/blob/v2.2.10/license/README.md)，JVM 及通用标准库还涉及以下来源。署名见 [NOTICE](NOTICE)。

- 集合实现中的 GWT 和无符号运算中的 Guava 代码适用 [Apache-2.0](licenses/Apache-2.0.txt)。
- 时间处理中的 ThreeTenBP 代码适用 [BSD-3-Clause](licenses/ThreeTenBP.txt)。
- JVM 数学函数中的 Boost 代码适用 [BSL-1.0](licenses/Boost.txt)。

## 构建及测试

| 组件 | 版本 | 用途与许可 |
| --- | --- | --- |
| [Gradle](https://github.com/gradle/gradle/tree/v9.4.1) | 9.4.1 | 仓库包含 Wrapper 脚本和 JAR，保留其原始声明，适用 [Apache-2.0](licenses/Apache-2.0.txt)。Gradle 发行包由 Wrapper 下载。 |
| [Android Gradle Plugin](https://developer.android.com/build/releases/gradle-plugin) | 9.2.1 | 构建插件，Apache-2.0。其内含组件见插件包中的 NOTICE。 |
| [JUnit 4](https://github.com/junit-team/junit4/tree/r4.13.2) | 4.13.2 | 单元测试，[EPL-1.0](licenses/JUnit.txt) |
| [Hamcrest Core](https://github.com/hamcrest/JavaHamcrest/tree/hamcrest-java-1.3) | 1.3 | JUnit 的测试依赖，[BSD-3-Clause](licenses/Hamcrest.txt) |
| [JSON-java](https://github.com/stleary/JSON-java/blob/20240303/LICENSE) | 20240303 | JVM 单元测试，上游该版本声明为 Public Domain。应用运行时使用 Android 提供的 org.json。 |

测试库由 Gradle 获取，不随正式应用打包。Android SDK、系统 WebView 等受各自条款约束。分发构建产物时，请随附适用的许可全文及署名。若变更依赖，请重新核对运行时和测试依赖树及上游声明。
