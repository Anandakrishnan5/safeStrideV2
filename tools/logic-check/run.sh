#!/bin/sh
# Compiles the platform-independent logic and runs the checks. Needs kotlinc + JDK. From the project root: sh tools/logic-check/run.sh
J=app/src/main/java/com/vast/safestride
kotlinc $J/Detection.kt $J/Planner.kt $J/DepthGeometry.kt $J/SuddenAppearanceDetector.kt $J/Fusion.kt $J/PdrTracker.kt \
  $J/IndoorMapper.kt $J/MapNavigator.kt $J/AssistantContext.kt tools/logic-check/LogicTest.kt -include-runtime -d /tmp/safestride-logic.jar 2>&1 | grep -E "error:" ; java -jar /tmp/safestride-logic.jar
