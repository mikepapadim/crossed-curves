///usr/bin/env -S -u TORNADOVM_HOME jbang "$0" "$@" ; exit $?
//JAVA 25+
//DESCRIPTION Do the smoothed hazards of a trial cross by chance? Thousands of simulated trials, in Java. Quarkus, jitNN, TornadoVM
//DEPS io.quarkus:quarkus-bom:4.0.1@pom
//DEPS io.quarkus:quarkus-rest-jackson
//DEPS io.quarkus:quarkus-smallrye-openapi
//DEPS ai.beestream:jitnn-nn:0.3.0
//DEPS io.github.beehive-lab:tornado-api:8.3.1-jdk22plus
//DEPS io.github.beehive-lab:tornado-runtime:8.3.1-jdk22plus
//DEPS io.github.beehive-lab:tornado-drivers-cuda:8.3.1-jdk22plus
//DEPS io.github.beehive-lab:tornado-drivers-metal:8.3.1-jdk22plus
//DEPS io.github.beehive-lab:tornado-cublas:8.3.1-jdk22plus
//DEPS io.github.beehive-lab:tornado-cudnn:8.3.1-jdk22plus
//DEPS io.github.beehive-lab:tornado-mlx:8.3.1-jdk22plus
//SOURCES src/main/java/demo/crossed/Main.java
//SOURCES src/main/java/demo/crossed/LabApi.java
//SOURCES src/main/java/demo/crossed/Lab.java
//SOURCES src/main/java/demo/crossed/Start.java
//SOURCES src/main/java/demo/crossed/trial/Classic.java
//SOURCES src/main/java/demo/crossed/trial/Crossing.java
//SOURCES src/main/java/demo/crossed/trial/Design.java
//SOURCES src/main/java/demo/crossed/trial/Draw.java
//SOURCES src/main/java/demo/crossed/trial/Fast.java
//SOURCES src/main/java/demo/crossed/trial/Fit.java
//SOURCES src/main/java/demo/crossed/trial/Kernels.java
//SOURCES src/main/java/demo/crossed/trial/Power.java
//SOURCES src/main/java/demo/crossed/trial/Simulation.java
//SOURCES src/main/java/demo/crossed/trial/Smoother.java
//SOURCES src/main/java/demo/crossed/trial/Spline.java
//SOURCES src/main/java/demo/crossed/trial/Summary.java
//SOURCES src/main/java/demo/crossed/trial/Trial.java
//FILES META-INF/resources/app.js=src/main/resources/META-INF/resources/app.js
//FILES META-INF/resources/index.html=src/main/resources/META-INF/resources/index.html
//FILES META-INF/resources/style.css=src/main/resources/META-INF/resources/style.css
//FILES application.properties=src/main/resources/application.properties
//FILES example.csv=src/main/resources/example.csv
//FILES code/Kernels.java=src/main/java/demo/crossed/trial/Kernels.java
//FILES code/Spline.java=src/main/java/demo/crossed/trial/Spline.java
//COMPILE_OPTIONS -parameters --add-modules=jdk.incubator.vector
//RUNTIME_OPTIONS --enable-native-access=ALL-UNNAMED --add-modules=jdk.incubator.vector -XX:MaxDirectMemorySize=16g
