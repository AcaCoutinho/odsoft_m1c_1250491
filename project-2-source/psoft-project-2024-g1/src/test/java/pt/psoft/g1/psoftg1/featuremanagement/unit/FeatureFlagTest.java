package pt.psoft.g1.psoftg1.featuremanagement.unit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import pt.psoft.g1.psoftg1.featuremanagement.model.FeatureFlag;
import pt.psoft.g1.psoftg1.featuremanagement.model.FeatureFlag.State;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class FeatureFlagTest {
    private final FeatureFlag flag = new FeatureFlag("related-books");

    @Test
    void aFeatureNobodyTouchedIsOff() {
        assertThat(flag.getState()).isEqualTo(State.OFF);
        assertThat(flag.isVisibleTo("ana@mail.pt")).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"OFF,false,false", "DARK,false,false", "BETA,true,false", "ON,true,true"})
    void theStateDecidesWhoSeesIt(State state, boolean betaUser, boolean otherUser) {
        flag.change(state, Set.of("ana@mail.pt"), "1,maria@gmail.com");

        assertThat(flag.isVisibleTo("ana@mail.pt")).isEqualTo(betaUser);
        assertThat(flag.isVisibleTo("rui@mail.pt")).isEqualTo(otherUser);
    }

    @Test
    void theAudienceIsKeptUnlessAnotherOneIsGiven() {
        flag.change(State.BETA, Set.of("ana@mail.pt"), "1,maria@gmail.com");
        flag.change(State.OFF, null, "1,maria@gmail.com");
        assertThat(flag.getBetaUsers()).containsExactly("ana@mail.pt");

        flag.change(State.BETA, Set.of("rui@mail.pt"), "1,maria@gmail.com");
        assertThat(flag.getBetaUsers()).containsExactly("rui@mail.pt");
    }

    @Test
    void aChangeRecordsItsAuthor() {
        flag.change(State.DARK, null, "1,maria@gmail.com");

        assertThat(flag.getModifiedBy()).isEqualTo("1,maria@gmail.com");
        assertThat(flag.getModifiedAt()).isNotNull();
    }
}
