$(document).ready(function() {
    mailService = new MailService();
    mailService.init();
    mailService.initRecipientSearch();
    templateService = new TemplateService()

    //Init cpr lookup function (element only exists when composing new mail or forwarding, not when answering)
    const cprInput = document.getElementById('patientCpr')
    if (cprInput) {
        cprInput.addEventListener('input', (event)=> mailService.onCprChange(event))
        cprInput.dispatchEvent(new Event("input"))
    }

    const messageTemplateSelect = document.getElementById('messageTemplateSelect')
    if (messageTemplateSelect) {
        messageTemplateSelect.addEventListener('change', (event)=> templateService.onTemplateSelectionChange(messageTemplateSelect))
    }

    // Ét bilag ad gangen, da serveren låser kladden, og Send venter, så ingen bilag mangler i forsendelsen
    if (typeof preloadedFiles !== 'undefined' && preloadedFiles && preloadedFiles.length > 0) {
        const sendButton = $("#sendButton");
        sendButton.prop("disabled", true);
        const preloadNext = function(index) {
            if (index >= preloadedFiles.length) {
                sendButton.prop("disabled", false);
                return;
            }
            const file = preloadedFiles[index];
            mailService.preLoadAttachment(file.fileName, file.content, file.size)
                .always(function() { preloadNext(index + 1); });
        };
        preloadNext(0);
    }

    // Append email signature to content field
    if (typeof emailSignature !== 'undefined' && emailSignature && emailSignature.trim().length > 0) {
        const contentField = document.getElementById('content');
        const existingContent = contentField.value.trim();
        if (existingContent.length === 0) {
            // New mail or answer: signature only
            contentField.value = "\n\n" + emailSignature;
        } else {
            // Forwarded mail: signature between new area and forwarded content
            contentField.value = "\n\n" + emailSignature + "\n\n" + existingContent;
        }
        // Update character counter
        var characterCount = contentField.value.length;
        $("#counter").text(characterCount);
    }

    // FHIR-specific initialization
    if (typeof fhirEnabled !== 'undefined' && fhirEnabled) {
        var categorySelect = document.getElementById('category');
        if (categorySelect) {
            // Emnet er kun krævet for 'Andet' (medcom-careCommunication-6)
            function markSubjectRequired(category) {
                var label = document.getElementById('subjectLabel');
                if (label) {
                    label.classList.toggle('required', category === 'other');
                }
            }
            // Høj prioritet må kun bruges med 'Vedr. henvisning'; svar og videresendelse starter ofte med den kategori valgt.
            function updatePriority(category) {
                var allowed = category === 'regarding-referral';
                var priorityCheckbox = $('#priority');
                priorityCheckbox.prop('disabled', !allowed);
                if (!allowed) {
                    priorityCheckbox.prop('checked', false);
                }
                // Virker også hvis iCheck først initialiseres efter os: den læser de native egenskaber.
                priorityCheckbox.iCheck('update');
                var hint = document.getElementById('priorityHint');
                if (hint) {
                    hint.style.display = allowed ? 'none' : 'inline';
                }
            }
            markSubjectRequired(categorySelect.value);
            updatePriority(categorySelect.value);

            categorySelect.addEventListener('change', function() {
                markSubjectRequired(this.value);
                updatePriority(this.value);
            });
        }

        var authorRoleSelect = document.getElementById('authorRole');
        if (authorRoleSelect) {
            var authorRoleTextRow = document.getElementById('authorRoleTextRow');
            function toggleAuthorRoleText() {
                if (authorRoleSelect.value === '__FREE_TEXT__') {
                    authorRoleTextRow.style.display = '';
                } else {
                    authorRoleTextRow.style.display = 'none';
                }
            }
            authorRoleSelect.addEventListener('change', toggleAuthorRoleText);
            toggleAuthorRoleText();
        }
    }
});

// Brugeren indsætter nummeret som det vises, med bindestreg.
function normaliserCpr(value) {
    return (value || '').replace(/[\s-]/g, '')
}

function MailService() {
    // Et bilag på 30 MB tager tid; sendes beskeden imens, går den uden filen.
    var uploadsIGang = 0;
    // Det første opslag sker automatisk ved indlæsning, hvor en videresendelse allerede bærer
    // patientens navn. Retter brugeren selv nummeret bagefter, skal navnet følge med.
    var foersteOpslag = true;
    // Kun en modtager fundet ud fra cpr må skiftes af et nyt opslag.
    var modtagerFraCpr = false;

    this.visUpload = function(filnavn) {
        var id = 'upload-' + Date.now();
        $('#attachments').append('<li id="' + id + '" class="text-muted">'
            + '<em class="fa fa-fw fa-spinner fa-spin"></em> '
            + '<span class="upload-navn"></span> <span class="upload-pct"></span></li>');
        var element = $('#' + id);
        element.find('.upload-navn').text(filnavn);
        uploadsIGang++;
        $('#sendButton').prop('disabled', true);
        return element;
    }

    this.uploadFaerdig = function(element) {
        element.remove();
        uploadsIGang--;
        if (uploadsIGang === 0) {
            $('#sendButton').prop('disabled', false);
        }
    }

    // Filer bremser valget af modtagere uden bilag; links gør ikke, de sendes som henvisning.
    this.hasFiles = function() {
        return (typeof forwardHasFiles !== 'undefined' && forwardHasFiles)
            || $('#attachments li.bilag-fil, #attachments li[id^="upload-"]').length > 0;
    }

    this.onRecipientChange = function(canReceiveAttachments, quiet) {
        var blocked = canReceiveAttachments === false;
        $('#attachFileButton').prop('disabled', blocked);
        $('#attachmentsBlockedHint').toggle(blocked);
        if (blocked && !quiet) {
            toastr.info('Modtageren kan ikke modtage bilag');
        }
    }

    this.initRecipientSearch = function() {
        if (typeof recipientBlocksAttachments !== 'undefined' && recipientBlocksAttachments) {
            mailService.onRecipientChange(false, true);
        }
        var recipientSelect = $('#recipient');
        if (!recipientSelect.length) {
            return;
        }
        recipientSelect.select2({
            theme: 'bootstrap4',
            placeholder: 'Søg på navn, adresse, lokationsnummer eller ydernummer',
            allowClear: true,
            language: {
                searching: function() { return 'Søger…'; },
                noResults: function() { return 'Ingen modtagere fundet'; },
                errorLoading: function() { return 'Modtagerne kunne ikke hentes'; }
            },
            ajax: {
                url: '/rest/recipients/search',
                delay: 250,
                data: function(params) {
                    // Afsenderen læses ved hvert opslag, så forslagene følger et skift af afsender.
                    return { q: params.term || '', sender: $('#sender').val() };
                },
                processResults: function(data) {
                    var hasFiles = mailService.hasFiles();
                    return {
                        results: data.map(function(r) {
                            return {
                                id: r.ean,
                                text: r.name,
                                description: r.description,
                                bilag: r.canReceiveAttachments,
                                disabled: hasFiles && !r.canReceiveAttachments
                            };
                        })
                    };
                }
            },
            templateResult: function(item) {
                if (!item.id) {
                    return item.text;
                }
                var result = $('<div>');
                result.append($('<div>').text(item.text));
                result.append($('<small class="text-muted">').text(item.description
                    + (item.disabled ? ' · kan ikke modtage bilag' : '')));
                return result;
            }
        });
        recipientSelect.on('select2:select', function(e) {
            modtagerFraCpr = false;
            $('#gpHint').text('');
            mailService.onRecipientChange(e.params.data.bilag);
        });
        recipientSelect.on('select2:clear', function() {
            modtagerFraCpr = false;
            mailService.onRecipientChange(true, true);
        });
        var preselected = recipientSelect.find('option:selected');
        if (preselected.val()) {
            mailService.onRecipientChange(preselected.data('bilag') !== false);
        }
    }

    this.selectRecipient = function(ean, name, canReceiveAttachments) {
        var recipientSelect = $('#recipient');
        recipientSelect.empty().append(new Option('', '', false, false))
            .append(new Option(name, ean, true, true)).trigger('change');
        modtagerFraCpr = true;
        mailService.onRecipientChange(canReceiveAttachments);
    }

    this.init = function() {
        $('#content').keyup(function() {
            var characterCount = $(this).val().length;
            $("#counter").text(characterCount);
        });

        var characterCount = $('#content').val().length;
        $("#counter").text(characterCount);


        $('#fileUpload').on('change', function() {
            var file = this.files[0];

            if (file.size > (70 * 1024 * 1024)) {
                this.value = ""; // clear selected file
                $("#modal-attachment").modal("toggle");

                setTimeout(function() {
                    toastr.warning('Den valgte fil er for stor (max 70 MB)');
                }, 500);

                return;
            }

            var filename = file.name;
            var formData = new FormData($('#uploadAttachmentForm')[0]);
            this.value = ""; // så den samme fil kan vælges igen efter en sletning
            var igang = mailService.visUpload(filename);
            $.ajax({
                url: "/rest/mails/" + newMailId + "/attachment/add",
                type: 'POST',
                headers: {
                    'X-CSRF-TOKEN': token
                },
                data: formData,
                cache: false,
                contentType: false,
                processData: false,
                xhr: function() {
                    var xhr = $.ajaxSettings.xhr();
                    if (xhr.upload) {
                        xhr.upload.addEventListener('progress', function(e) {
                            if (e.lengthComputable) {
                                igang.find('.upload-pct').text(Math.round(e.loaded / e.total * 100) + '%');
                            }
                        });
                    }
                    return xhr;
                },
                success: function(data, textStatus, jQxhr) {
                    mailService.uploadFaerdig(igang);
                    if (data != '') {
                        var ulElement = $('#attachments');
                        var txtHtml  = '<li id="attachment-' + data + '" class="bilag-fil">\n';
                        txtHtml += '<a style="color: black;" title="Slet vedhæftning" onclick="mailService.removeAttachment(' + data + ');"><em class="fa fa-fw fa-remove"></em></a>\n';
                        txtHtml += '<span>' + filename + '</span>\n';
                        txtHtml += '</li>';

                        ulElement.append(txtHtml);
                    }
                },
                error: function(jqXHR, textStatus, errorThrown) {
                    mailService.uploadFaerdig(igang);
                    defaultErrorHandler(jqXHR, textStatus, errorThrown);
                }
            });
        });
    }

    this.removeAttachment = function(id) {
        $.ajax({
            url: "/rest/mails/" + newMailId + "/attachment/" + id + "/delete",
            type: 'POST',
            headers: {
                'X-CSRF-TOKEN': token
            },
            success: function(data, textStatus, jQxhr) {
                $('#attachment-' + id).remove();
            },
            error: defaultErrorHandler
        });
    }

    this.toggleLinkForm = function() {
        $('#linkForm').toggle();
        $('#linkTitle').focus();
    }

    this.addLink = function() {
        $.ajax({
            url: "/rest/mails/" + newMailId + "/attachment/add-url",
            type: 'POST',
            headers: {
                'X-CSRF-TOKEN': token,
                'Content-Type': 'application/json'
            },
            data: JSON.stringify({
                title: $('#linkTitle').val(),
                url: $('#linkUrl').val()
            }),
            success: function(attachmentId) {
                var title = $('#linkTitle').val() || $('#linkUrl').val();
                var ulElement = $('#attachments');
                var txtHtml  = '<li id="attachment-' + attachmentId + '">\n';
                txtHtml += '<a style="color: black;" title="Slet vedhæftning" onclick="mailService.removeAttachment(' + attachmentId + ');"><em class="fa fa-fw fa-remove"></em></a>\n';
                txtHtml += '<em class="fa fa-fw fa-link"></em>\n';
                txtHtml += '<span>' + $('<div>').text(title).html() + '</span>\n';
                txtHtml += '</li>';
                ulElement.append(txtHtml);

                $('#linkTitle').val('');
                $('#linkUrl').val('');
                $('#linkForm').hide();
            },
            error: defaultErrorHandler
        });
    }

    this.preLoadAttachment = function(fileName, content, size) {
        return $.ajax({
            url: "/rest/mails/" + newMailId + "/attachment/add-preloaded",
            type: 'POST',
            headers: {
                'X-CSRF-TOKEN': token,
                'Content-Type': 'application/json'
            },
            data: JSON.stringify({
                fileName: fileName,
                content: content
            }),
            success: function(attachmentId, textStatus, jQxhr) {
                if (attachmentId != '') {
                    var ulElement = $('#attachments');
                    var txtHtml  = '<li id="attachment-' + attachmentId + '" class="bilag-fil">\n';
                    txtHtml += '<a style="color: black;" title="Slet vedhæftning" onclick="mailService.removeAttachment(' + attachmentId + ');"><em class="fa fa-fw fa-remove"></em></a>\n';
                    txtHtml += '<span>' + fileName + '</span>\n';
                    txtHtml += '</li>';

                    ulElement.append(txtHtml);
                }
            },
            error: function(jqXHR, textStatus, errorThrown) {
                defaultErrorHandler(jqXHR, textStatus, errorThrown);
            }
        });
    }

    this.send = function() {
        var sendButton = $("#sendButton");
        var sendButtonHtml = sendButton.html();
        sendButton.prop("disabled", true);
        sendButton.html('<i class="fa fa-spinner fa-spin"></i> Sender...');

        var recipient = "";
        var patientName = "";
        var patientCpr = "";
        var subject = "";
        var senderIdentifier = "";
        if (!answer) {
            recipient = $("#recipient").val();
            patientName = $("#patientName").val();
            patientCpr = normaliserCpr($("#patientCpr").val());
            senderIdentifier = $("#sender").val();
        }
        if ($("#subject").length) {
            subject = $("#subject").val();
        }

        var body = {
            subject : subject,
            content : $("#content").val(),
            recipientEan : recipient,
            answer : answer,
            patientStatus: "inaktiv",
            patientName: patientName,
            patientCpr: patientCpr,
            highPriority: $("#priority").prop("checked"),
            senderIdentifier: senderIdentifier,
            caseId: caseId
        };

        // Add FHIR fields if enabled
        if (typeof fhirEnabled !== 'undefined' && fhirEnabled) {
            var categoryEl = document.getElementById('category');
            if (categoryEl) {
                body.category = categoryEl.value;
            }

            var authorNameEl = document.getElementById('authorName');
            if (authorNameEl) {
                body.authorName = authorNameEl.value;
            }

            var authorRoleEl = document.getElementById('authorRole');
            if (authorRoleEl) {
                body.authorRole = authorRoleEl.value !== '__FREE_TEXT__' ? authorRoleEl.value : '';
            }

            var authorRoleTextEl = document.getElementById('authorRoleText');
            if (authorRoleTextEl && authorRoleEl && authorRoleEl.value === '__FREE_TEXT__') {
                body.authorRoleText = authorRoleTextEl.value;
            }

            var authorPhoneEl = document.getElementById('authorPhone');
            if (authorPhoneEl) {
                body.authorPhone = authorPhoneEl.value;
            }
        }

        $.ajax({
            url: "/rest/mails/" + newMailId + "/send",
            type : 'post',
            contentType: 'application/json',
            headers: {
                'X-CSRF-TOKEN': token
            },
            data : JSON.stringify(body),
            success: function(data, textStatus, jQxhr) {
                toastr.success("Beskeden er sendt!");

                if (typeof sendOnlyUser !== 'undefined' && sendOnlyUser) {
                    setTimeout(() => { window.location.href = "/receipt/" + data; }, 1000);
                    return;
                }

                if (data == null || data == "") {
                    setTimeout(() => {window.location.href="/mailbox/INBOX"}, 1000);
                } else {
                    setTimeout(() => {window.location.href="/receipt/" + data}, 5000);
                }
            },
            error: function(jqXHR, textStatus, errorThrown) {
                sendButton.prop("disabled", false);
                sendButton.html(sendButtonHtml);
                defaultErrorHandler(jqXHR, textStatus, errorThrown);
            }
        });
    }

    this.onCprChange = async (event) => {
        const vedIndlaesning = foersteOpslag
        foersteOpslag = false
        const cprValue = normaliserCpr(event.target.value)
        const hint = document.getElementById('gpHint')
        if (!cprValue || cprValue.length !== 10) {
            if (hint) hint.textContent = ''
            return
        }

        const url = cprLookupUrl + cprValue + '/extended'
        const response = await fetch(url, {
            headers: {
                'Content-Type': 'application/json',
                'X-CSRF-TOKEN': token
            }
        })

        if (!response.ok) {
            console.error('CPR/SF0830 lookup failed', response.status, response.statusText)
            return
        }

        const data = await response.json()

        const nameInput = document.getElementById('patientName')
        // Videresender man en besked, følger patientens navn med beskeden og må ikke overskrives
        // af opslaget ved indlæsning — modtageren skal se den samme patient som afsenderen skrev om.
        if (nameInput && data.patientName && !(vedIndlaesning && nameInput.value.trim())) {
            nameInput.value = data.patientName
        }

        const recipientSelect = $('#recipient')
        if (recipientSelect.length && recipientSelect.val() && !modtagerFraCpr) {
            if (hint) {
                const laege = data.matchedRecipientName || data.doctorPraksisbetegnelse
                hint.textContent = laege && data.matchedRecipientEan !== recipientSelect.val() ? 'Borgerens læge: ' + laege : ''
            }
            return
        }

        const rydModtager = () => {
            if (recipientSelect.length && recipientSelect.val()) {
                recipientSelect.val(null).trigger('change')
                modtagerFraCpr = false
                mailService.onRecipientChange(true, true)
            }
        }

        if (data.matchedRecipientEan && recipientSelect.length) {
            if (mailService.hasFiles() && !data.matchedRecipientCanReceiveAttachments) {
                rydModtager()
                if (hint) hint.textContent = 'Borgerens læge: ' + data.matchedRecipientName + ' – kan ikke modtage bilag'
                return
            }
            mailService.selectRecipient(data.matchedRecipientEan, data.matchedRecipientName, data.matchedRecipientCanReceiveAttachments)
            if (hint) hint.textContent = ''
            return
        }

        rydModtager()

        if (hint) {
            if (data.doctorPraksisbetegnelse) {
                hint.textContent = 'Borgerens læge: ' + data.doctorPraksisbetegnelse +
                    (data.doctorYdernummer ? ' (ydernr. ' + data.doctorYdernummer + ')' : '') +
                    ' – ikke i modtagerlisten'
            } else {
                hint.textContent = 'Ingen læge fundet for denne borger'
            }
        }
    }
}

/**
 * Appends the user's email signature to the given content string.
 * Returns the content unchanged if no signature is configured.
 */
function appendSignature(content) {
    if (typeof emailSignature === 'undefined' || !emailSignature || emailSignature.trim().length === 0) {
        return content;
    }
    const trimmed = content ? content.trim() : "";
    if (trimmed.length === 0) {
        return "\n\n" + emailSignature;
    }
    return trimmed + "\n\n" + emailSignature;
}

class TemplateService {

    constructor(){}

    onSaveTemplateModalOpen(){
        this,this.resetSaveTemplateform()
        $("#saveTemplateModal").modal("show");
    }

    onSaveTemplate(){
        const subjectInput = document.getElementById('subject')
        const highPriorityInput= document.getElementById('priority')
        const contentInput= document.getElementById('content')

        const nameInput = document.getElementById('templateNameInput')

        const subject = subjectInput.value || ''
        const isHighPriority = highPriorityInput.checked || false
        const content = contentInput.value || ''
        const name = nameInput.value

        if (!name) {
            const errorElement = document.getElementById('templateNameError')
            errorElement.classList.remove('invisible')
            return
        }

        this.#postTemplate({
            name: name,
            subject : subject,
            isHighPriority : isHighPriority,
            content : content
        })


        $("#saveTemplateModal").modal("hide");
    }

    resetSaveTemplateform() {
        const nameInput = document.getElementById('templateNameInput')
        nameInput.value = ''
        const errorElement = document.getElementById('templateNameError')
        errorElement.classList.add('invisible')
    }



    async #postTemplate(templateData){
        const url = `/${restUrl}/template/save`

        const response = await fetch(url, {
            method: "POST",
            headers: {
                "Content-Type": "application/json",
                'X-CSRF-TOKEN': token
            },
            body : JSON .stringify( templateData)
        })

        if (!response.ok) {
            console.error(response.statusText)
            errorHandler("Fejl! Skabelonen blev ikke gemt")
        }

        toastr.success("Skabelon gemt!");
    }

    onTemplateSelectionChange(selectElement) {

        //get template id
        const selectedValues = [...selectElement.selectedOptions].map( option => option.value)
        const templateId = selectedValues.length > 0 ? selectedValues[0] : null
        if (!templateId) {return;}

        const contentInput= document.getElementById('content')

        console.log(contentInput.value)

        //check if the template would overwrite existing input
        if (contentInput.value ) {
            //if so warn the user
            swal({
                html: true,
                title : "Brug skabelon",
                text : "Skabelon vil overskrive eksisterende emne og besked. Er du sikker på at du vil fortsætte?",
                type : "info",
                showCancelButton : true,
                confirmButtonColor : "#DD6B55",
                confirmButtonText : 'Fortsæt',
                cancelButtonText : 'Annuller',
                closeOnConfirm : true,
                closeOnCancel : true
            },
            (isConfirmed) => {
                console.log('confirmation', isConfirmed)
                if (isConfirmed) {
                    this.#fetchTemplateContent(templateId)

                }
            });

        } else {
            this.#fetchTemplateContent(templateId)
        }
    }

    async #fetchTemplateContent(templateId) {
        const subjectInput = document.getElementById('subject')
        const highPriorityInput= document.getElementById('priority')
        const contentInput= document.getElementById('content')

        //fetch the template content
        const url = `/${restUrl}/template/${templateId}`
        const response = await fetch(url, {
            headers: {
                "Content-Type": "application/json",
                'X-CSRF-TOKEN': token
            },
        })

        if (!response) {
            console.error("Server responded with error", response.statusText)
            errorHandler("Fejl! Kunne ikke hente skabelonens indhold")
        }

        //fill input fields with template content, then re-append signature
        const responseTemplateObject = await response.json()

        subjectInput.value = responseTemplateObject.subject
        highPriorityInput.value = responseTemplateObject.highPriority
        contentInput.value = appendSignature(responseTemplateObject.content)

        // Update character counter after template + signature insertion
        $("#counter").text(contentInput.value.length);
    }
}