package com.katixo.integration.capabilities.verification.adapter.out.karza;

import com.katixo.integration.capabilities.verification.domain.model.ResolvedRoute;
import com.katixo.integration.capabilities.verification.domain.port.out.VerificationAdapter;
import org.springframework.stereotype.Component;

import java.util.Map;

/** KARZA_VAHAN_RC adapter (Karza, OAuth) — thin over the shared {@link KarzaClient}. */
@Component
public class KarzaVehicleRcAdapter implements VerificationAdapter {

    private final KarzaClient karza;

    public KarzaVehicleRcAdapter(KarzaClient karza) {
        this.karza = karza;
    }

    @Override public String svcName() { return "KARZA_VAHAN_RC"; }

    @Override public Map<String, Object> call(ResolvedRoute route, Map<String, Object> mappedRequest) {
        return karza.post(route, mappedRequest);
    }
}
