# ---- 1. Build: this part never leaves the build machine ----
# $BUILDPLATFORM: the build runs on the processor of your machine, also when the image is for another one.
FROM --platform=$BUILDPLATFORM eclipse-temurin:21-jdk-noble AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN sh mvnw -q dependency:go-offline
COPY src src
RUN sh mvnw -q package -DskipTests && cp target/sentinel-*.jar /application.jar
# Splits the jar: libraries change rarely, our code changes daily. So a new version uploads only a few hundred kB.
RUN java -Djarmode=tools -jar /application.jar extract --layers --destination /layers

# The embedding model becomes part of the image. A pod must not need the internet to start.
# The checksum makes sure that nobody changed the file on the way.
ADD --chmod=644 --checksum=sha256:e3dde332c13808c718680e7bf74a574e7e5d06f55bd6e1527e51509dcb8206f3 \
    https://media.githubusercontent.com/media/spring-projects/spring-ai/refs/heads/main/models/spring-ai-transformers/src/main/resources/onnx/all-MiniLM-L6-v2/model.onnx /model/model.onnx
ADD --chmod=644 --checksum=sha256:da0e79933b9ed51798a3ae27893d3c5fa4a201126cef75586296df9b4d2c62a0 \
    https://raw.githubusercontent.com/spring-projects/spring-ai/main/models/spring-ai-transformers/src/main/resources/onnx/all-MiniLM-L6-v2/tokenizer.json /model/tokenizer.json

# ---- 2. Run: only Java, our code and the model. No Maven, no source code. ----
# Not "alpine": the embedding library needs the normal C library of Linux.
FROM eclipse-temurin:21-jre-noble
WORKDIR /app
COPY --from=build /model/ /app/model/
COPY --from=build /layers/dependencies/ ./
COPY --from=build /layers/spring-boot-loader/ ./
COPY --from=build /layers/snapshot-dependencies/ ./
COPY --from=build /layers/application/ ./

# All files that Java writes go to /tmp. So the rest of the image can be read-only.
ENV SPRING_AI_EMBEDDING_TRANSFORMER_ONNX_MODELURI=file:/app/model/model.onnx \
    SPRING_AI_EMBEDDING_TRANSFORMER_TOKENIZER_URI=file:/app/model/tokenizer.json \
    SPRING_AI_EMBEDDING_TRANSFORMER_CACHE_DIRECTORY=/tmp/models \
    DJL_CACHE_DIR=/tmp/djl \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=45 -XX:+ExitOnOutOfMemoryError"

# A number, not a name. Kubernetes can then check that it is not root.
USER 10001:10001
EXPOSE 8080 8081
ENTRYPOINT ["java", "-jar", "application.jar"]
