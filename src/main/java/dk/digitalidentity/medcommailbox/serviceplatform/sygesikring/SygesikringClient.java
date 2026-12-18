package dk.digitalidentity.medcommailbox.serviceplatform.sygesikring;

import dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.ServiceplatformFault;
import dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.SygesikringsoplysningerLaesRequestType;
import dk.digitalidentity.medcommailbox.serviceplatform.sygesikring.generated.SygesikringsoplysningerLaesResponseType;

// Transport-abstraktion for SF0830-opslag. Samme signatur som den genererede
// JAX-WS-port, så SSRService's fejlhåndtering (ServiceplatformFault/
// WebServiceException) er ens uanset om kaldet går in-process (CXF/WS-Trust)
// eller via serviceplatform-broker'ens HTTP-API.
public interface SygesikringClient {

	SygesikringsoplysningerLaesResponseType sygesikringsoplysningerLaes(SygesikringsoplysningerLaesRequestType request) throws ServiceplatformFault;
}
