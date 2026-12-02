FROM eclipse-temurin:25-jdk-resolute

ENV ANDROID_HOME=/opt/android-sdk
ENV GRADLE_HOME=/opt/gradle
ENV PATH="${PATH}:${ANDROID_HOME}/cmdline-tools/latest/bin:${ANDROID_HOME}/platform-tools:${GRADLE_HOME}/bin"

# Install dependencies
RUN apt-get update && apt-get install -y --no-install-recommends \
    unzip wget && \
    rm -rf /var/lib/apt/lists/*

# Install Gradle 9.9.3 (matches gradle-wrapper.properties)
RUN wget -q https://services.gradle.org/distributions/gradle-9.9.3-bin.zip -O /tmp/gradle.zip && \
    unzip -q /tmp/gradle.zip -d /opt && \
    mv /opt/gradle-9.9.3 ${GRADLE_HOME} && \
    rm /tmp/gradle.zip

# Install Android command-line tools
RUN mkdir -p ${ANDROID_HOME}/cmdline-tools && \
    wget -q https://dl.google.com/android/repository/commandlinetools-linux-17093898_latest.zip -O /tmp/cmdline-tools.zip && \
    unzip -q /tmp/cmdline-tools.zip -d ${ANDROID_HOME}/cmdline-tools && \
    mv ${ANDROID_HOME}/cmdline-tools/cmdline-tools ${ANDROID_HOME}/cmdline-tools/latest && \
    rm /tmp/cmdline-tools.zip

# Accept licenses and install SDK components
RUN yes | sdkmanager --licenses > /dev/null 2>&1 && \
    sdkmanager "platforms;android-37.2" "build-tools;37.0.0" "platform-tools"

WORKDIR /app
COPY . .

# Generate the Gradle wrapper
RUN gradle wrapper --gradle-version 9.9.3

# Entrypoint: generate keystore if missing (from mounted folder), then build
CMD [ "/bin/bash", "-c", "\
    if [ ! -f /keystore/release.jks ]; then \
        echo 'Generating signing keystore (first time only)...' && \
        keytool -genkey -v \
            -keystore /keystore/release.jks \
            -keyalg RSA -keysize 2048 -validity 10000 \
            -alias scantoupload \
            -storepass android -keypass android \
            -dname 'CN=Scan to Upload, O=Ruepp, L=Unknown, ST=Unknown, C=US'; \
    else \
        echo 'Using existing keystore from mounted folder.'; \
    fi && \
    if [ ! -f /keystore/keystore.properties ]; then \
        printf 'storeFile=/keystore/release.jks\\nstorePassword=android\\nkeyAlias=scantoupload\\nkeyPassword=android\\n' > /keystore/keystore.properties; \
    fi && \
    cp /keystore/keystore.properties /app/keystore.properties && \
    ./gradlew assembleRelease --no-daemon && \
    cp /app/app/build/outputs/apk/release/*.apk /output/ \
"]
