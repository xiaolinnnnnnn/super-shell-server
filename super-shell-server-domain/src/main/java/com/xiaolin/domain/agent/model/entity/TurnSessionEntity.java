package com.xiaolin.domain.agent.model.entity;

import com.google.adk.events.Event;
import com.google.adk.sessions.SessionKey;
import com.google.adk.sessions.State;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TurnSessionEntity {

    private SessionKey sessionKey;
    private State state;
    private List<Event> rawEvents;
    private Instant lastUpdateTime;

}