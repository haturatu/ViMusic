.PHONY: build adbinstall release lint detekt clean

NEWPIPEEXTRACTOR_REPO := https://github.com/TeamNewPipe/NewPipeExtractor
NEWPIPEEXTRACTOR_REF := $(shell sed -n 's/^newpipe_extractor[[:blank:]]*=[[:blank:]]*"\([^"]*\)".*/\1/p' gradle/libs.versions.toml)
NEWPIPEEXTRACTOR_DIR := build/newpipeextractor-$(NEWPIPEEXTRACTOR_REF)
NEWPIPEEXTRACTOR_ANDROID10_PATCH := $(abspath patches/newpipeextractor-android10.patch)

build: $(NEWPIPEEXTRACTOR_DIR)
	NEWPIPE_EXTRACTOR_DIR=$(NEWPIPEEXTRACTOR_DIR) ./gradlew assembleHttp3Debug

adbinstall: $(NEWPIPEEXTRACTOR_DIR)
	NEWPIPE_EXTRACTOR_DIR=$(NEWPIPEEXTRACTOR_DIR) ./gradlew installHttp3Debug

release: $(NEWPIPEEXTRACTOR_DIR)
	NEWPIPE_EXTRACTOR_DIR=$(NEWPIPEEXTRACTOR_DIR) ./gradlew --no-daemon assembleHttp3Release
	NEWPIPE_EXTRACTOR_DIR=$(NEWPIPEEXTRACTOR_DIR) ./gradlew --no-daemon assembleHttp2OnlyRelease

lint: $(NEWPIPEEXTRACTOR_DIR)
	NEWPIPE_EXTRACTOR_DIR=$(NEWPIPEEXTRACTOR_DIR) ./gradlew lint

detekt: $(NEWPIPEEXTRACTOR_DIR)
	NEWPIPE_EXTRACTOR_DIR=$(NEWPIPEEXTRACTOR_DIR) ./gradlew detekt

$(NEWPIPEEXTRACTOR_DIR):
	mkdir -p "$(@D)"
	@set -e; \
		checkout=$$(mktemp -d "$(@D)/newpipeextractor.XXXXXX"); \
		trap 'rm -rf "$$checkout"' EXIT; \
		git -c advice.detachedHead=false clone --depth 1 --branch "$(NEWPIPEEXTRACTOR_REF)" "$(NEWPIPEEXTRACTOR_REPO)" "$$checkout/$(@F)"; \
		git -C "$$checkout/$(@F)" apply "$(NEWPIPEEXTRACTOR_ANDROID10_PATCH)"; \
		if [ ! -d "$@" ]; then mv "$$checkout/$(@F)" "$(@D)/" || test -d "$@"; fi

clean:
	rm -rf build
