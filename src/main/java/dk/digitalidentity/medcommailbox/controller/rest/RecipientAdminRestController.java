package dk.digitalidentity.medcommailbox.controller.rest;

import dk.digitalidentity.medcommailbox.datatables.RecipientDatatableDao;
import dk.digitalidentity.medcommailbox.datatables.model.RecipientDatatable;
import dk.digitalidentity.medcommailbox.security.RequireAdminAccess;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.jpa.datatables.mapping.DataTablesInput;
import org.springframework.data.jpa.datatables.mapping.DataTablesOutput;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RequireAdminAccess
@RestController
@RequiredArgsConstructor
public class RecipientAdminRestController {

	private final RecipientDatatableDao recipientDatatableDao;

	// Kun de modtagere SOR kender; rækker oprettet af indgående beskeder findes kun for beskedernes skyld.
	@PostMapping("/rest/admin/recipients/list")
	public DataTablesOutput<RecipientDatatable> list(@Valid @RequestBody DataTablesInput input) {
		return recipientDatatableDao.findAll(input, (root, query, cb) -> cb.isNotNull(root.get("sorUpdated")));
	}
}
