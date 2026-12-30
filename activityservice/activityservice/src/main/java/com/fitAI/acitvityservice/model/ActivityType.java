package com.fitAI.acitvityservice.model;

public enum ActivityType {
        RUNNING,
        WALKING,
        CYCLING,
        SWIMMING,
        @com.fasterxml.jackson.annotation.JsonAlias("WEIGHTLIFTING")
        WEIGHT_TRAINING,
        YOGA,
        HIIT,
        CARDIO,
        STREATCHING,
        OTHER,

}
