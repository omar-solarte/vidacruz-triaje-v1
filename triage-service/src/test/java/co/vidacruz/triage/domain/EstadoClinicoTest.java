package co.vidacruz.triage.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class EstadoClinicoTest {

    static Stream<Arguments> transiciones() {
        return Stream.of(
                Arguments.of(EstadoClinico.REGISTRADO, EstadoClinico.EN_CONSULTA, true),
                Arguments.of(EstadoClinico.REGISTRADO, EstadoClinico.ALTA, true),
                Arguments.of(EstadoClinico.EN_CONSULTA, EstadoClinico.ALTA, true),
                Arguments.of(EstadoClinico.EN_CONSULTA, EstadoClinico.REGISTRADO, false),
                Arguments.of(EstadoClinico.ALTA, EstadoClinico.EN_CONSULTA, false),
                Arguments.of(EstadoClinico.ALTA, EstadoClinico.REGISTRADO, false),
                Arguments.of(EstadoClinico.ALTA, EstadoClinico.ALTA, false),
                Arguments.of(EstadoClinico.REGISTRADO, EstadoClinico.REGISTRADO, false),
                Arguments.of(EstadoClinico.EN_CONSULTA, EstadoClinico.EN_CONSULTA, false));
    }

    @ParameterizedTest(name = "{0} -> {1} = {2}")
    @MethodSource("transiciones")
    void validaTransiciones(EstadoClinico desde, EstadoClinico hacia, boolean valida) {
        assertThat(desde.puedePasarA(hacia)).isEqualTo(valida);
    }
}
