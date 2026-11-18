package io.disputeiq.dispute.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.disputeiq.platform.tenancy.TenantId;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class DisputeStateMachineTest {

    @Test
    void enforcesLifecycleStateMachineAndTerminalStates() {
        DisputeCase initial =
                DisputeCase.fileNew(
                        TenantId.random(),
                        "idem-1",
                        "NET-1",
                        "CARDNET_SYNTH",
                        "10.4",
                        15000L,
                        "USD",
                        "Merchant",
                        "Unauthorized charge",
                        Instant.parse("2026-11-18T10:00:00Z"));

        assertThat(initial.state()).isEqualTo(DisputeState.FILED);
        assertThat(initial.state().isTerminal()).isFalse();

        DisputeCase collecting = initial.transitionTo(DisputeState.EVIDENCE_COLLECTION);
        DisputeCase triaging = collecting.transitionTo(DisputeState.AI_TRIAGE);
        DisputeCase awaiting = triaging.transitionTo(DisputeState.AWAITING_REVIEW);
        DisputeCase responded = awaiting.transitionTo(DisputeState.RESPONDED);
        DisputeCase won = responded.transitionTo(DisputeState.WON);

        assertThat(won.state()).isEqualTo(DisputeState.WON);
        assertThat(won.state().isTerminal()).isTrue();

        assertThatThrownBy(() -> initial.transitionTo(DisputeState.WON))
                .isInstanceOf(InvalidDisputeTransitionException.class);
        assertThatThrownBy(() -> won.transitionTo(DisputeState.RESPONDED))
                .isInstanceOf(InvalidDisputeTransitionException.class);
    }
}
