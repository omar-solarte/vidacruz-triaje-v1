package co.vidacruz.asistente.infrastructure.web;

import co.vidacruz.asistente.application.EstadoUrgencias;
import co.vidacruz.asistente.application.RagService;
import co.vidacruz.asistente.application.RespuestaAsistente;
import co.vidacruz.asistente.application.VistaUrgenciasService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/asistente")
public class AsistenteController {

    public record ConsultaRequest(
            @NotBlank(message = "pregunta es obligatoria")
            @Size(min = 3, max = 500, message = "pregunta debe tener entre 3 y 500 caracteres")
            String pregunta) {
    }

    private final RagService rag;
    private final VistaUrgenciasService vista;

    public AsistenteController(RagService rag, VistaUrgenciasService vista) {
        this.rag = rag;
        this.vista = vista;
    }

    @PostMapping("/consulta")
    public Mono<RespuestaAsistente> consultar(@Valid @RequestBody ConsultaRequest req) {
        return rag.consultar(req.pregunta().trim());
    }

    @GetMapping("/estado-urgencias")
    public Mono<EstadoUrgencias> estado() {
        return vista.estado();
    }
}
