#!/bin/sh
# Gradle wrapper startup script for Unix/macOS
# Note: ensure gradle/wrapper/gradle-wrapper.jar is present (run 'gradle wrapper' or Android Studio Sync if missing).
APP_HOME=$(cd "$(dirname "$0")" && pwd)
exec java -Xmx64m -Xms64m -Dorg.gradle.appname="gradlew" -classpath "$APP_HOME/gradle/wrapper/gradle-wrapper.jar" org.gradle.wrapper.GradleWrapperMain "$@"
