package com.ragagent.model.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 调试观测（键序＝声明序，与旧 TreeMap 字母序一致）；未采集的键不输出。
 */
public record ModelDebugObservations(
        @JsonInclude(JsonInclude.Include.NON_NULL) Integer answerCharacters,
        @JsonInclude(JsonInclude.Include.NON_NULL) Integer dimension,
        @JsonInclude(JsonInclude.Include.NON_NULL) Integer reasoningCharacters,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean reasoningReturned,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean requestedThinking,
        @JsonInclude(JsonInclude.Include.NON_NULL) Integer resultCount,
        @JsonInclude(JsonInclude.Include.NON_NULL) Integer segmentCount,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean stream,
        @JsonInclude(JsonInclude.Include.NON_NULL) Integer textCharacters,
        @JsonInclude(JsonInclude.Include.NON_NULL) String thinkingControl,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean thinkingParameterSent) {

    /** 采集器：各调试分支按需 set，输出仍是不可变 record（未设置为 null＝不输出）。 */
    public static final class Builder {
        private Integer answerCharacters;
        private Integer dimension;
        private Integer reasoningCharacters;
        private Boolean reasoningReturned;
        private Boolean requestedThinking;
        private Integer resultCount;
        private Integer segmentCount;
        private Boolean stream;
        private Integer textCharacters;
        private String thinkingControl;
        private Boolean thinkingParameterSent;

        public Builder answerCharacters(int value) {
            this.answerCharacters = value;
            return this;
        }

        public Builder dimension(int value) {
            this.dimension = value;
            return this;
        }

        public Builder reasoningCharacters(int value) {
            this.reasoningCharacters = value;
            return this;
        }

        public Builder reasoningReturned(boolean value) {
            this.reasoningReturned = value;
            return this;
        }

        public Builder requestedThinking(boolean value) {
            this.requestedThinking = value;
            return this;
        }

        public Builder resultCount(int value) {
            this.resultCount = value;
            return this;
        }

        public Builder segmentCount(int value) {
            this.segmentCount = value;
            return this;
        }

        public Builder stream(boolean value) {
            this.stream = value;
            return this;
        }

        public Builder textCharacters(int value) {
            this.textCharacters = value;
            return this;
        }

        public Builder thinkingControl(String value) {
            this.thinkingControl = value;
            return this;
        }

        public Builder thinkingParameterSent(boolean value) {
            this.thinkingParameterSent = value;
            return this;
        }

        public ModelDebugObservations build() {
            return new ModelDebugObservations(answerCharacters, dimension, reasoningCharacters,
                    reasoningReturned, requestedThinking, resultCount, segmentCount, stream,
                    textCharacters, thinkingControl, thinkingParameterSent);
        }
    }
}
