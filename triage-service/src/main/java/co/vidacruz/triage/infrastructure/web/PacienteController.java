package co.vidacruz.triage.infrastructure.web;

import co.vidacruz.triage.application.TriageService;
import co.vidacruz.triage.infrastructure.web.Dtos.AuditoriaResponse;
import co.vidacruz.triage.infrastructure.web.Dtos.CambiarEstadoRequest;
import co.vidacruz.triage.infrastructure.web.Dtos.PacienteResponse;
import co.vidacruz.triage.infrastructure.web.Dtos.RegistroResponse;
import jakarta.validation.Valid;
import java.net.URI;
import java.time.Clock;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/triage/pacientes")
public class PacienteController {

    private final TriageService service;
    private final Clock clock;

    public PacienteController(TriageService service, Clock clock) {
        this.service = service;
        this.clock = clock;
    }

    @PostMapping
    public Mono<ResponseEntity<RegistroResponse>> registrar(@Valid @RequestBody RegistrarPacienteRequest req) {
        return service.registrar(req.aComando())
                .map(p -> ResponseEntity.created(URI.create("/triage/pacientes/" + p.id())).body(RegistroResponse.de(p)));
    }

    @PatchMapping("/{id}/estado")
    public Mono<PacienteResponse> cambiarEstado(@PathVariable UUID id, @Valid @RequestBody CambiarEstadoRequest req) {
        return service.cambiarEstado(id, req.estado()).map(p -> PacienteResponse.de(p, clock.instant()));
    }

    @GetMapping("/{id}")
    public Mono<PacienteResponse> obtener(@PathVariable UUID id) {
        return service.obtener(id).map(p -> PacienteResponse.de(p, clock.instant()));
    }

    /** Solo lectura: la auditoria no se puede modificar ni borrar por API (RN-04). */
    @GetMapping("/{id}/auditoria")
    public Flux<AuditoriaResponse> auditoria(@PathVariable UUID id) {
        return service.auditoria(id).map(AuditoriaResponse::de);
    }
}
