package dk.digitalidentity.medcommailbox.session;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import org.springframework.stereotype.Component;
import org.springframework.web.context.annotation.SessionScope;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

@Component
@SessionScope
@Getter
@Setter
public class UserSession implements Serializable {
	@Serial
	private static final long serialVersionUID = 1L;

	private LandingInfo landingInfo;
	private Long lastSentMailId;

	@Getter(AccessLevel.NONE)
	private final Set<Long> ownedDraftIds = Collections.synchronizedSet(new HashSet<>());

	public void registerDraft(long id) {
		ownedDraftIds.add(id);
	}

	public boolean ownsDraft(long id) {
		return ownedDraftIds.contains(id);
	}

	public void releaseDraft(long id) {
		ownedDraftIds.remove(id);
	}

	private LandingInfo getAndResetLandingInfo() {
		final LandingInfo result = landingInfo;
		landingInfo = null;
		return result;
	}

}
