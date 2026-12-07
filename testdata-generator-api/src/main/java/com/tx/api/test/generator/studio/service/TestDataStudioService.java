package com.tx.api.test.generator.studio.service;

import com.tx.api.test.generator.studio.model.StudioCaseDraft;
import com.tx.api.test.generator.studio.model.StudioCaseVersion;
import com.tx.api.test.generator.studio.audit.CaseAudit;
import com.google.gson.Gson;
import com.tx.api.test.generator.studio.config.StudioDatasourceSettings;
import com.tx.api.test.generator.studio.config.StudioProperties;
import com.tx.api.test.generator.catalog.OperationPage;
import com.tx.api.test.generator.studio.dto.SpecActivityView;
import com.tx.api.test.generator.studio.dto.RunView;
import com.tx.api.test.generator.studio.collection.CollectionDocuments;
import com.tx.api.test.generator.studio.collection.HeaderRules;
import com.tx.api.test.generator.studio.collection.CollectionFormat;
import com.tx.api.test.generator.studio.collection.CollectionExporter;
import com.tx.api.test.generator.studio.collection.CollectionImporter;
import com.tx.api.test.generator.studio.collection.EnvironmentExporter;
import com.tx.api.test.generator.studio.collection.EnvironmentImporter;
import com.tx.api.test.generator.studio.collection.EnvironmentMapper;
import com.tx.api.test.generator.studio.collection.EnvironmentOverlay;
import com.tx.api.test.generator.studio.collection.EnvironmentScope;
import com.tx.api.test.generator.studio.collection.StudioEnvironment;
import com.tx.api.test.generator.studio.collection.StudioEnvironmentCaseOverlay;
import com.tx.api.test.generator.studio.collection.StudioVariable;
import com.tx.api.test.generator.studio.collection.StudioVariables;
import com.tx.api.test.generator.studio.collection.SharedSettings;
import com.tx.api.test.generator.studio.dto.CollectionVariables;
import com.tx.api.test.generator.studio.dto.GlobalVariables;
import com.tx.api.test.generator.studio.dto.CollectionExport;
import com.tx.api.test.generator.studio.dto.CollectionImportResult;
import com.tx.api.test.generator.studio.dto.CopyEnvironmentOverlayRequest;
import com.tx.api.test.generator.studio.dto.EnvironmentExport;
import com.tx.api.test.generator.studio.dto.EnvironmentImportResult;
import com.tx.api.test.generator.studio.dto.EnvironmentSummary;
import com.tx.api.test.generator.studio.dto.SaveEnvironmentRequest;
import com.tx.api.test.generator.studio.dto.ExportEnvironmentRequest;
import com.tx.api.test.generator.studio.dto.ExportRequest;
import com.tx.api.test.generator.studio.dto.RequestFileView;
import com.tx.api.test.generator.studio.dto.RunAuth;
import com.tx.api.test.generator.studio.dto.RunPlanRequest;
import com.tx.api.test.generator.studio.dto.RunPlanResult;
import com.tx.api.test.generator.studio.dto.ValidatePlanCaseEntry;
import com.tx.api.test.generator.studio.dto.ValidatePlanResult;
import com.tx.api.test.generator.studio.dto.RunTestRequest;
import com.tx.api.test.generator.studio.dto.RunTestResult;
import com.tx.api.test.generator.studio.dto.SaveSpecRequest;
import com.tx.api.test.generator.studio.dto.CaseVersionView;
import com.tx.api.test.generator.studio.dto.RestoreCaseVersionRequest;
import com.tx.api.test.generator.studio.dto.SaveTestDataRequest;
import com.tx.api.test.generator.studio.dto.SaveTestPlanRequest;
import com.tx.api.test.generator.studio.dto.TestCaseView;
import com.tx.api.test.generator.studio.dto.TestPlanView;
import com.tx.api.test.generator.studio.collection.StudioEnvironmentNetwork;
import com.tx.api.test.generator.studio.model.CaseLifecycle;
import com.tx.api.test.generator.studio.model.LoadedSpec;
import com.tx.api.test.generator.studio.model.StoredEnvironment;
import com.tx.api.test.generator.studio.model.StudioRequestFile;
import com.tx.api.test.generator.studio.model.StudioTestCase;
import com.tx.api.test.generator.studio.safety.SafetyContext;
import com.tx.api.test.generator.studio.model.StudioTestPlan;
import com.tx.api.test.generator.studio.api.ConflictException;
import com.tx.api.test.generator.studio.audit.StudioAuditService;
import com.tx.api.test.generator.studio.concurrency.OptimisticConcurrency;
import com.tx.api.test.generator.studio.dto.AuditEventView;
import com.tx.api.test.generator.studio.cache.StudioCacheDiagnostics;
import com.tx.api.test.generator.studio.storage.StudioStorage;
import com.tx.api.test.generator.studio.tenant.EntitlementService;
import com.tx.api.test.generator.studio.tenant.ForbiddenException;
import com.tx.api.test.generator.studio.tenant.TenantContext;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;

@Service
public class TestDataStudioService {

    private static final String NA = "NA";
    private static final long MAX_REQUEST_FILE_BYTES = 20L * 1024 * 1024;
    private static final Gson JSON = new Gson();
    private static final Logger log = LoggerFactory.getLogger(TestDataStudioService.class);

    static final int MAX_ACTIVITY_SPECS = 100;

    private final SpecCatalogService specCatalogService;
    private final StudioProperties properties;
    private final StudioStorage studioStorage;
    private final TestRunService testRunService;
    private final RunHistoryService runHistoryService;
    private final EntitlementService entitlements;
    private final StudioAuditService auditService;
    private final StudioDatasourceSettings datasourceSettings;
    private final StudioCacheDiagnostics cacheDiagnostics;
    private final com.tx.api.test.generator.studio.safety.SafetyPolicyService safetyPolicies;

    public TestDataStudioService(SpecCatalogService specCatalogService, StudioProperties properties,
                                 StudioStorage studioStorage, TestRunService testRunService,
                                 RunHistoryService runHistoryService,
                                 @org.springframework.beans.factory.annotation.Autowired(required = false)
                                 EntitlementService entitlements,
                                 StudioAuditService auditService,
                                 StudioDatasourceSettings datasourceSettings,
                                 StudioCacheDiagnostics cacheDiagnostics,
                                 @org.springframework.beans.factory.annotation.Autowired(required = false)
                                 com.tx.api.test.generator.studio.safety.SafetyPolicyService safetyPolicies) {
        this.specCatalogService = specCatalogService;
        this.properties = properties;
        this.studioStorage = studioStorage;
        this.testRunService = testRunService;
        this.runHistoryService = runHistoryService;
        this.entitlements = entitlements;
        this.auditService = auditService;
        this.datasourceSettings = datasourceSettings;
        this.cacheDiagnostics = cacheDiagnostics;
        this.safetyPolicies = safetyPolicies;
    }

    public List<TestPlanView> listPlans(String specId) {
        specCatalogService.requireSpec(specId);
        return ensureDefaultPlan(specId).stream().map(this::toPlanView).toList();
    }

    public TestPlanView createPlan(String specId, SaveTestPlanRequest request) {
        specCatalogService.requireSpec(specId);
        ensureDefaultPlan(specId);
        String name = requirePlanName(request == null ? null : request.name(), null);
        rejectDuplicatePlanName(specId, name, null);
        StudioTestPlan plan = new StudioTestPlan();
        plan.setId(UUID.randomUUID().toString());
        plan.setSpecId(specId);
        plan.setName(name);
        plan.setDescription(request == null ? null : StringUtils.trimToNull(request.description()));
        studioStorage.savePlan(plan);
        return toPlanView(plan);
    }

    public TestPlanView updatePlan(String specId, String planId, SaveTestPlanRequest request) {
        StudioTestPlan plan = requirePlan(specId, planId);
        String name = requirePlanName(request == null ? null : request.name(), plan.getName());
        rejectDuplicatePlanName(specId, name, planId);
        plan.setName(name);
        plan.setDescription(request == null ? null : StringUtils.trimToNull(request.description()));
        studioStorage.savePlan(plan);
        return toPlanView(plan);
    }

    public void deletePlan(String specId, String planId) {
        requirePlan(specId, planId);
        List<StudioTestPlan> plans = studioStorage.listPlans(specId);
        if (plans.size() <= 1) {
            throw new IllegalArgumentException("A spec must keep at least one test plan");
        }
        studioStorage.deletePlan(planId);
        log.info("Deleted plan {} from spec {}", planId, specId);
    }

    private static final int CASE_VERSIONS_SCANNED = 200;
    private static final int CASE_VERSIONS_SHOWN = 50;

    public TestCaseView create(SaveTestDataRequest request) {
        StudioTestCase testCase = new StudioTestCase();
        testCase.setId(UUID.randomUUID().toString());
        apply(testCase, request, true);
        RequestFileSupport.stampTestCaseId(testCase.getRequestBody(), testCase.getId());
        studioStorage.saveTestCase(testCase);
        bindCaseFiles(testCase);
        saveOverlay(testCase, request);
        auditService.recordCaseCreated(testCase);
        auditPublished(testCase, true);
        log.info("Saved case {} ({}) on spec {}", testCase.getId(), testCase.getTestName(), testCase.getSpecId());
        return toView(testCase, request == null ? null : request.environmentId());
    }

    public TestCaseView update(String id, SaveTestDataRequest request) {
        String environmentId = request == null ? null : request.environmentId();
        StudioTestCase base = requireCase(id);
        boolean wasDraft = CaseLifecycle.isDraft(base);
        StudioCaseDraft draft = wasDraft ? null : studioStorage.findCaseDraft(id).orElse(null);
        if (!wasDraft && requestsDraft(request)) {
            return saveDraftChanges(base, draft, request, environmentId);
        }
        assertCaseRevision(base, request, environmentId);
        boolean publishing = !wasDraft && requestsPublish(request);
        if (publishing) {
            assertDraftUnchanged(base, draft, request, environmentId);
            assertPublishedUnchanged(base, draft, request, environmentId);
        }
        StudioTestCase testCase = applyOverlay(base, environmentId);
        apply(testCase, request, false);
        applyCaseWriteOptionsForSave(testCase, request);
        RequestFileSupport.stampTestCaseId(testCase.getRequestBody(), testCase.getId());
        try {
            studioStorage.saveTestCase(testCase);
        } catch (com.tx.api.test.generator.studio.concurrency.StaleRevisionException stale) {
            StudioTestCase latest = applyOverlay(requireCase(id), environmentId);
            throw new com.tx.api.test.generator.studio.api.ConflictException(stale.getMessage(), toView(latest, environmentId));
        }
        bindCaseFiles(testCase);
        saveOverlay(testCase, request);
        auditService.recordCaseUpdated(testCase);
        auditPublished(testCase, wasDraft || (publishing && draft != null));
        StudioTestCase persisted = requireCase(id);
        if (draft != null && (publishing || Boolean.TRUE.equals(request.keepDraft()))) {
            settleDraft(draft, persisted, publishing);
        }
        log.info("Updated case {} ({}) on spec {}", persisted.getId(), persisted.getTestName(), persisted.getSpecId());
        return toView(persisted, environmentId);
    }

    /** Saves changes to a published case beside it: runs, export and CI keep using the published version. */
    private TestCaseView saveDraftChanges(StudioTestCase base, StudioCaseDraft existing, SaveTestDataRequest request,
                                          String environmentId) {
        assertDraftUnchanged(base, existing, request, environmentId);
        StudioTestCase preview = EnvironmentOverlay.copy(applyOverlay(base, environmentId));
        apply(preview, request, false);
        RequestFileSupport.stampTestCaseId(preview.getRequestBody(), base.getId());
        CaseAudit.stampUpdate(preview, Instant.now());
        StudioCaseDraft draft = new StudioCaseDraft();
        draft.setTestCaseId(base.getId());
        draft.setDocumentJson(CaseDraftDocument.write(request));
        draft.setBaseRevision(existing == null ? base.getRevision() : existing.getBaseRevision());
        // New draft content moves the draft's revision on; settling it after an Enabled change doesn't.
        draft.setRevision(existing == null ? 1 : existing.getRevision() + 1);
        draft.setUpdatedAt(preview.getUpdatedAt());
        draft.setUpdatedByLabel(preview.getUpdatedByLabel());
        studioStorage.saveCaseDraft(draft);
        removeAbandonedDraftFiles(existing, base.getId(), base.getRequestBody(), request.requestBody());
        auditService.recordCaseDraftSaved(base);
        log.info("Saved draft changes to case {} ({})", base.getId(), base.getTestName());
        return toView(base, environmentId);
    }

    /** Throws the draft changes away. The published version was never touched. */
    public TestCaseView discardDraft(String id, String environmentId) {
        StudioTestCase base = requireCase(id);
        StudioCaseDraft draft = studioStorage.findCaseDraft(id).orElse(null);
        if (draft != null) {
            studioStorage.deleteCaseDraft(id);
            removeAbandonedDraftFiles(draft, id, base.getRequestBody());
            auditService.recordCaseDraftDiscarded(base);
            log.info("Discarded draft changes to case {} ({})", id, base.getTestName());
        }
        return toView(base, environmentId);
    }

    /** Newest first. A row that only changed a setting such as Enabled isn't a version anyone would go back to. */
    public List<CaseVersionView> caseVersions(String id) {
        StudioTestCase testCase = requireCase(id);
        List<StudioCaseVersion> stored = studioStorage.listCaseVersions(id, CASE_VERSIONS_SCANNED);
        List<StudioCaseVersion> versions = new ArrayList<>();
        List<Map<String, Object>> documents = new ArrayList<>();
        for (int index = stored.size() - 1; index >= 0; index--) {
            Map<String, Object> document = CaseVersionDocument.read(stored.get(index).documentJson());
            if (documents.isEmpty() || !CaseVersionDocument.sameContent(documents.get(0), document)) {
                versions.add(0, stored.get(index));
                documents.add(0, document);
            }
        }
        Map<String, Object> published = CaseVersionDocument.of(testCase);
        Set<String> files = storedFileIds(id);
        List<CaseVersionView> views = new ArrayList<>();
        for (int index = 0; index < versions.size() && index < CASE_VERSIONS_SHOWN; index++) {
            StudioCaseVersion version = versions.get(index);
            Map<String, Object> document = documents.get(index);
            views.add(new CaseVersionView(version.id(), version.publishedAt(), version.publishedByLabel(),
                    index == 0 && CaseVersionDocument.sameContent(published, document),
                    !files.containsAll(RequestFileSupport.fileIds(document.get("requestBody"))),
                    CaseVersionDocument.forView(document)));
        }
        return views;
    }

    /** Publishes an earlier version's content as a new version, and ends any draft changes. Enabled and environments stay. */
    public TestCaseView restoreCaseVersion(String id, String versionId, RestoreCaseVersionRequest request) {
        StudioTestCase base = requireCase(id);
        String environmentId = request == null ? null : request.environmentId();
        StudioCaseVersion version = studioStorage.listCaseVersions(id, CASE_VERSIONS_SCANNED).stream()
                .filter(item -> item.id().equals(versionId))
                .findFirst()
                .orElseThrow(() -> new NoSuchElementException("Version not found: " + versionId));
        Map<String, Object> document = CaseVersionDocument.read(version.documentJson());
        if (!storedFileIds(id).containsAll(RequestFileSupport.fileIds(document.get("requestBody")))) {
            throw new IllegalArgumentException("This version uses an uploaded file that is no longer stored, so it can't be restored");
        }
        Long expectedRevision = request == null ? null : request.expectedRevision();
        Long expectedDraft = request == null ? null : request.expectedDraftRevision();
        SaveTestDataRequest checked = CaseVersionDocument.toRequest(document, base, expectedRevision, expectedDraft, false);
        assertCaseRevision(base, checked, environmentId);
        assertDraftUnchanged(base, studioStorage.findCaseDraft(id).orElse(null), checked, environmentId);
        // Checked just above. A draft's own "published version moved on" check doesn't apply when the draft is being ended.
        update(id, CaseVersionDocument.toRequest(document, base, expectedRevision, expectedDraft, true));
        clearOverlay(base.getSpecId(), environmentId, id);
        StudioTestCase persisted = requireCase(id);
        auditService.recordCaseRestored(persisted, version.publishedAt());
        log.info("Restored case {} ({}) to version {}", id, persisted.getTestName(), versionId);
        return toView(persisted, environmentId);
    }

    private Set<String> storedFileIds(String caseId) {
        Set<String> ids = new HashSet<>();
        for (StudioRequestFile file : studioStorage.listRequestFiles(caseId)) {
            if (file != null) {
                ids.add(file.getFileId());
            }
        }
        return ids;
    }

    private void settleDraft(StudioCaseDraft draft, StudioTestCase persisted, boolean publishing) {
        if (publishing) {
            studioStorage.deleteCaseDraft(persisted.getId());
            removeAbandonedDraftFiles(draft, persisted.getId(), persisted.getRequestBody());
            return;
        }
        // A setting such as Enabled changed, not the content, so the draft still applies.
        draft.setBaseRevision(persisted.getRevision());
        studioStorage.saveCaseDraft(draft);
    }

    /** A file uploaded for draft changes goes when nothing refers to it any more, or an export would carry it. */
    private void removeAbandonedDraftFiles(StudioCaseDraft draft, String caseId, Object... keptBodies) {
        if (draft == null) {
            return;
        }
        Set<String> kept = new LinkedHashSet<>();
        for (Object body : keptBodies) {
            kept.addAll(CaseDraftDocument.bodyFileIds(body));
        }
        for (String fileId : CaseDraftDocument.fileIds(draft.getDocumentJson())) {
            if (!kept.contains(fileId)) {
                studioStorage.deleteRequestFile(caseId, fileId);
            }
        }
    }

    private static boolean requestsDraft(SaveTestDataRequest request) {
        return request != null && StringUtils.isNotBlank(request.lifecycle())
                && CaseLifecycle.DRAFT.equals(CaseLifecycle.normalize(request.lifecycle()));
    }

    private static boolean requestsPublish(SaveTestDataRequest request) {
        return request != null && !Boolean.TRUE.equals(request.keepDraft())
                && StringUtils.isNotBlank(request.lifecycle())
                && CaseLifecycle.READY.equals(CaseLifecycle.normalize(request.lifecycle()));
    }

    private void assertDraftUnchanged(StudioTestCase base, StudioCaseDraft draft, SaveTestDataRequest request,
                                      String environmentId) {
        if (draft == null || OptimisticConcurrency.force(request.forceOverwrite())) {
            return;
        }
        Long expected = request.expectedDraftRevision();
        if (expected == null || draft.getRevision() != expected) {
            throw new ConflictException("Someone else saved draft changes to this case. Reload their copy or overwrite.",
                    toView(base, environmentId));
        }
    }

    private void assertPublishedUnchanged(StudioTestCase base, StudioCaseDraft draft, SaveTestDataRequest request,
                                          String environmentId) {
        if (draft == null || OptimisticConcurrency.force(request.forceOverwrite())) {
            return;
        }
        if (draft.getBaseRevision() == null || draft.getBaseRevision() != base.getRevision()) {
            throw new ConflictException("The published version changed after these draft changes were started. "
                    + "Reload to review it, or overwrite it with your changes.", toView(base, environmentId));
        }
    }

    public List<AuditEventView> caseAuditHistory(String caseId, int limit) {
        requireCase(caseId);
        return auditService.listForCase(caseId, limit);
    }

    public void delete(String id) {
        delete(id, null);
    }

    public void delete(String id, String environmentId) {
        StudioTestCase testCase = requireCase(id);
        if (StringUtils.isBlank(environmentId)) {
            removeCase(testCase);
            return;
        }
        StudioEnvironment environment = loadEnvironment(testCase.getSpecId(), environmentId);
        String environmentName = environment == null ? null : environment.name();
        if (StringUtils.isBlank(environmentName)) {
            throw new NoSuchElementException("Environment not found: " + environmentId);
        }
        List<String> names = EnvironmentScope.normalize(testCase.getEnvironments());
        if (names == null) {
            List<String> remaining = otherEnvironmentNames(testCase.getSpecId(), environmentName);
            if (remaining.isEmpty()) {
                removeCase(testCase);
                return;
            }
            testCase.setEnvironments(remaining);
            studioStorage.saveTestCase(testCase);
            clearOverlay(testCase.getSpecId(), environmentId, testCase.getId());
            return;
        }
        if (!EnvironmentScope.visible(names, environmentName)) {
            throw new NoSuchElementException("Test case not found in environment: " + environmentName);
        }
        if (names.size() == 1) {
            removeCase(testCase);
            return;
        }
        testCase.setEnvironments(names.stream()
                .filter(name -> !EnvironmentScope.matchesIgnoreCase(name, environmentName))
                .toList());
        studioStorage.saveTestCase(testCase);
        clearOverlay(testCase.getSpecId(), environmentId, testCase.getId());
    }

    private void removeCase(StudioTestCase testCase) {
        auditService.recordCaseDeleted(testCase.getSpecId(), testCase.getId(), testCase.getTestName());
        log.info("Deleted case {} ({}) from spec {}", testCase.getId(), testCase.getTestName(), testCase.getSpecId());
        removeOverlays(testCase.getSpecId(), testCase.getId());
        studioStorage.deleteRequestFilesForCase(testCase.getId());
        studioStorage.deleteTestCase(testCase.getId());
    }

    private void assertCaseRevision(StudioTestCase current, SaveTestDataRequest request, String environmentId) {
        if (request == null) {
            return;
        }
        try {
            OptimisticConcurrency.ensureCurrent(
                    current.getRevision(), request.expectedRevision(), request.forceOverwrite());
        } catch (ConflictException conflict) {
            throw new ConflictException(conflict.getMessage(), toView(current, environmentId));
        }
    }

    private void applyCaseWriteOptions(StudioTestCase testCase, SaveTestDataRequest request) {
        if (request == null) {
            return;
        }
        testCase.setForceOverwrite(OptimisticConcurrency.force(request.forceOverwrite()));
        if (OptimisticConcurrency.checkRequired(request.expectedRevision(), request.forceOverwrite())) {
            testCase.setExpectedRevision(request.expectedRevision());
        }
    }

    /**
     * {@link #update} checked the request against the revision it read; the write repeats that check, so a save
     * that lands in between is refused rather than overwritten.
     */
    private void applyCaseWriteOptionsForSave(StudioTestCase testCase, SaveTestDataRequest request) {
        if (request == null) {
            return;
        }
        boolean force = OptimisticConcurrency.force(request.forceOverwrite());
        testCase.setForceOverwrite(force);
        testCase.setExpectedRevision(force ? null : testCase.getRevision());
    }

    private List<String> otherEnvironmentNames(String specId, String exceptName) {
        List<String> names = new ArrayList<>();
        for (StoredEnvironment stored : studioStorage.listEnvironments(specId)) {
            if (stored == null || StringUtils.isBlank(stored.getName())
                    || EnvironmentScope.matchesIgnoreCase(stored.getName(), exceptName)) {
                continue;
            }
            names.add(stored.getName());
        }
        return EnvironmentScope.normalize(names) == null ? List.of() : EnvironmentScope.normalize(names);
    }

    public TestCaseView get(String id, String environmentId) {
        return toView(requireCase(id), environmentId);
    }

    public List<TestCaseView> list(String specId, String planId, String operationKey, String environmentId) {
        if (StringUtils.isNotBlank(specId) && StringUtils.isNotBlank(planId)) {
            requirePlan(specId, planId);
        }
        StudioEnvironment environment = loadEnvironment(specId, environmentId);
        String environmentName = environment == null ? null : environment.name();
        List<StudioTestCase> cases = studioStorage.listTestCases(specId, planId, operationKey).stream()
                .filter(testCase -> EnvironmentScope.visible(testCase.getEnvironments(), environmentName))
                .toList();
        if (StringUtils.isBlank(specId)) {
            return cases.stream().map(testCase -> toView(testCase, environment)).toList();
        }
        Map<String, StudioCaseDraft> drafts = new LinkedHashMap<>();
        for (StudioCaseDraft draft : studioStorage.listCaseDrafts(specId)) {
            drafts.put(draft.getTestCaseId(), draft);
        }
        return cases.stream()
                .map(testCase -> toView(testCase, environment, drafts.get(testCase.getId())))
                .toList();
    }

    public RunTestResult run(RunTestRequest request) {
        if (entitlements != null) {
            entitlements.requireAndIncrementRun();
        }
        if (request == null) {
            throw new IllegalArgumentException("caseId or testCase is required");
        }
        String environmentId = resolveRunEnvironmentId(request);
        StudioTestCase testCase;
        if (request.testCase() != null) {
            testCase = StringUtils.isNotBlank(request.caseId())
                    ? applyOverlay(requireCase(request.caseId()), environmentId)
                    : new StudioTestCase();
            if (StringUtils.isNotBlank(request.caseId())) {
                testCase.setId(request.caseId());
            }
            apply(testCase, request.testCase(), StringUtils.isBlank(testCase.getId()));
        } else if (StringUtils.isNotBlank(request.caseId())) {
            testCase = applyOverlay(requireCase(request.caseId()), environmentId);
        } else {
            throw new IllegalArgumentException("caseId or testCase is required");
        }
        testCase = withShared(withLiveResponseSchema(testCase));
        String trigger = request.testCase() == null
                ? RunHistoryService.TRIGGER_CASE
                : RunHistoryService.TRIGGER_TRY;
        RunVariables scope = runVariables(testCase.getSpecId(), environmentId, request.secrets());
        Map<String, String> variables = scope.newScope();
        StudioEnvironmentNetwork network = network(testCase.getSpecId(), environmentId);
        OutboundUrlPolicy.Scope outbound = outboundScope(testCase.getSpecId(), environmentId);
        // A run of what's in the editor (Send) is never covered by an approval: only the stored published case is.
        SafetyContext safety = testRunService.safetyContext(outbound, request.confirmEnvironment(),
                request.testCase() != null);
        List<ExecutedCase> priors = runPrerequisites(testCase, request.auth(), variables, environmentId, scope, network,
                safety);
        boolean priorFailed = !priors.isEmpty() && !priors.get(priors.size() - 1).result().passed();
        List<StudioTestCase> recordedCases = new ArrayList<>();
        List<RunTestResult> recordedResults = new ArrayList<>();
        for (ExecutedCase prior : priors) {
            recordedCases.add(prior.testCase());
            recordedResults.add(prior.result());
        }
        RunTestResult lastPrior = priorFailed ? priors.get(priors.size() - 1).result() : null;
        RunTestResult result = priorFailed
                ? testRunService.skipped(testCase, lastPrior.blocked()
                        ? PlanRun.blockedReason(lastPrior.testName())
                        : PlanRun.stopReason(lastPrior.testName()))
                : executeCase(testCase, request.auth(), variables, network, outbound, scope, request.dataRow(), safety);
        recordedCases.add(testCase);
        recordedResults.add(result);
        runHistoryService.recordCases(trigger, environmentId, recordedCases, recordedResults);
        if (priorFailed) {
            log.info("Skipped {} for case {} because {} failed", trigger, testCase.getId(),
                    priors.get(priors.size() - 1).result().testName());
        } else {
            log.info("Finished {} for case {} passed={}", trigger, testCase.getId(), result.passed());
        }
        return result;
    }

    /**
     * Sends the case once, or once per data row ({@code onlyRow}, 1-based, sends just that row, as Send does). With
     * rows the result sums them up and lists each row's result in {@code iterations}.
     */
    private RunTestResult executeCase(StudioTestCase testCase, RunAuth auth, Map<String, String> variables,
                                      StudioEnvironmentNetwork network, OutboundUrlPolicy.Scope outbound,
                                      RunVariables scope, Integer onlyRow, SafetyContext safety) {
        List<DataRows.Row> rows = DataRows.parse(testCase.getDataRows());
        if (rows.isEmpty()) {
            return scope.mask(testRunService.execute(testCase, auth, variables, network, outbound, safety));
        }
        if (onlyRow != null) {
            if (onlyRow < 1 || onlyRow > rows.size()) {
                throw new IllegalArgumentException("Data row " + onlyRow + " doesn't exist; this case has "
                        + rows.size() + " rows");
            }
            rows = List.of(rows.get(onlyRow - 1));
        }
        // Every row goes through production safety on its own, sharing the run's context.
        return DataRowRun.run(testCase, rows, variables, (row, rowVariables) ->
                scope.mask(testRunService.execute(row, auth, rowVariables, network, outbound, safety)));
    }

    private List<ExecutedCase> runPrerequisites(StudioTestCase testCase, RunAuth auth,
                                                Map<String, String> variables, String environmentId,
                                                RunVariables scope, StudioEnvironmentNetwork network,
                                                SafetyContext safety) {
        if (testCase == null || scope.names().containsAll(CaseVariables.placeholderNames(testCase))) {
            return List.of();
        }
        if (StringUtils.isBlank(testCase.getSpecId()) || StringUtils.isBlank(testCase.getPlanId())) {
            return List.of();
        }
        String environmentName = environmentName(testCase.getSpecId(), environmentId);
        List<StudioTestCase> priors = CaseVariables.prerequisites(
                withShared(testCase.getSpecId(),
                        studioStorage.listTestCases(testCase.getSpecId(), testCase.getPlanId(), null)),
                testCase, scope.names());
        List<ExecutedCase> ran = new ArrayList<>();
        for (StudioTestCase prior : priors) {
            if (!EnvironmentScope.visible(prior.getEnvironments(), environmentName)) {
                continue;
            }
            RunTestResult priorResult = executeCase(
                    withShared(withLiveResponseSchema(applyOverlay(prior, environmentId))), auth, variables, network,
                    outboundScope(testCase.getSpecId(), environmentId), scope, null, safety);
            ran.add(new ExecutedCase(prior, priorResult));
            if (!priorResult.passed()) {
                break;
            }
        }
        return ran;
    }

    private record ExecutedCase(StudioTestCase testCase, RunTestResult result) {
    }

    public RunPlanResult runPlan(RunPlanRequest request) {
        if (request == null || StringUtils.isBlank(request.specId()) || StringUtils.isBlank(request.planId())) {
            throw new IllegalArgumentException("specId and planId are required");
        }
        request.requireOptions();
        if (entitlements != null) {
            entitlements.requireAndIncrementRun();
        }
        requirePlan(request.specId(), request.planId());
        List<StudioTestCase> storedCases = withShared(request.specId(),
                studioStorage.listTestCases(request.specId(), request.planId(), null));
        String environmentName = requireEnvironmentNameForScopedCases(
                request.specId(), request.environmentId(), storedCases, "run this plan");
        String environmentId = request.environmentId();
        RunVariables scope = runVariables(request.specId(), environmentId, request.secrets());
        List<StudioTestCase> cases = chosenWithPrerequisites(
                CaseVariables.orderForChain(storedCases), request.caseIds(), scope.names());
        Map<String, String> variables = scope.newScope();
        StudioEnvironmentNetwork network = network(request.specId(), environmentId);
        OutboundUrlPolicy.Scope outboundScope = outboundScope(request.specId(), environmentId);
        SafetyContext safety = testRunService.safetyContext(outboundScope, request.confirmEnvironment(), false);
        PlanRun.Outcome outcome = PlanRun.execute(cases, new PlanRun.Actions() {
            @Override
            public boolean runnable(StudioTestCase testCase) {
                return !CaseLifecycle.isDraft(testCase)
                        && !"N".equalsIgnoreCase(StringUtils.trimToEmpty(testCase.getEnabled()))
                        && EnvironmentScope.visible(testCase.getEnvironments(), environmentName);
            }

            @Override
            public RunTestResult execute(StudioTestCase testCase) {
                try {
                    return executeCase(withShared(withLiveResponseSchema(applyOverlay(testCase, environmentId))),
                            request.auth(), variables, network, outboundScope, scope, null, safety);
                } catch (com.tx.api.test.generator.studio.tenant.UnauthenticatedException
                         | com.tx.api.test.generator.studio.tenant.ForbiddenException access) {
                    throw access;
                } catch (RuntimeException unexpected) {
                    // One case that can't be sent fails on its own; the rest of the plan still runs.
                    log.warn("Run plan: case {} could not be sent", testCase.getId(), unexpected);
                    return testRunService.couldNotSend(testCase, unexpected.getMessage());
                }
            }

            @Override
            public boolean mayRetry(StudioTestCase testCase) {
                // A write that reached a protected target (Shadow mode) is never sent twice.
                return safety.mayRetry(testCase.getId());
            }

            @Override
            public RunTestResult skip(StudioTestCase testCase, String reason) {
                return testRunService.skipped(testCase,
                        reason == null ? PlanRun.notRunnableReason(testCase, environmentName) : reason);
            }

            @Override
            public boolean defined(String name) {
                return variables.containsKey(name);
            }
        }, new PlanRun.Options(request.continuesOnFailure(), request.delayMillis(), request.retryCount()));
        String historyTrigger = request.caseIds() != null
                ? RunHistoryService.TRIGGER_CASE
                : RunHistoryService.TRIGGER_PLAN;
        runHistoryService.recordPlan(historyTrigger, request.specId(), request.planId(), environmentId,
                outcome.results(), cases);
        log.info("Finished plan {} on spec {} passed={} failed={} skipped={} blocked={} continueOnFailure={} "
                        + "delayMs={} retries={}", request.planId(), request.specId(), outcome.passed(), outcome.failed(),
                outcome.skipped(), outcome.blocked(), request.continuesOnFailure(), request.delayMillis(),
                request.retryCount());
        return new RunPlanResult(request.specId(), request.planId(), outcome.passed(), outcome.failed(),
                outcome.skipped(), outcome.failed() == 0 && outcome.passed() > 0, outcome.results(),
                outcome.blocked());
    }

    /** The chosen cases, plus earlier cases they need extracted values from, in run order. Null means all of them. */
    private static List<StudioTestCase> chosenWithPrerequisites(List<StudioTestCase> ordered, List<String> caseIds,
                                                                Set<String> defined) {
        if (caseIds == null) {
            return ordered;
        }
        Set<String> keep = new HashSet<>();
        caseIds.stream().filter(StringUtils::isNotBlank).forEach(keep::add);
        List<StudioTestCase> chosen = ordered.stream().filter(testCase -> keep.contains(testCase.getId())).toList();
        if (chosen.isEmpty()) {
            throw new IllegalArgumentException("None of the chosen cases are in this plan");
        }
        for (StudioTestCase testCase : chosen) {
            CaseVariables.prerequisites(ordered, testCase, defined).forEach(prior -> keep.add(prior.getId()));
        }
        return ordered.stream().filter(testCase -> keep.contains(testCase.getId())).toList();
    }

    public ValidatePlanResult validatePlan(RunPlanRequest request) {
        if (request == null || StringUtils.isBlank(request.specId()) || StringUtils.isBlank(request.planId())) {
            throw new IllegalArgumentException("specId and planId are required");
        }
        requirePlan(request.specId(), request.planId());
        List<StudioTestCase> storedCases = withShared(request.specId(),
                studioStorage.listTestCases(request.specId(), request.planId(), null));
        String environmentName = requireEnvironmentNameForScopedCases(
                request.specId(), request.environmentId(), storedCases, "validate this plan");
        List<StudioTestCase> cases = CaseVariables.orderForChain(storedCases);
        List<String> warnings = new ArrayList<>();
        List<ValidatePlanCaseEntry> executionOrder = new ArrayList<>();
        int runnableCount = 0;
        int skippedDisabled = 0;
        int skippedDraft = 0;
        int skippedEnvironment = 0;
        Set<String> availableExtracts = new LinkedHashSet<>(
                runVariables(request.specId(), request.environmentId(), null).names());
        availableExtracts.addAll(declaredSecretNames(request.specId(), request.environmentId()));
        for (StudioTestCase testCase : cases) {
            if (CaseLifecycle.isDraft(testCase)) {
                skippedDraft++;
                continue;
            }
            if ("N".equalsIgnoreCase(StringUtils.trimToEmpty(testCase.getEnabled()))) {
                skippedDisabled++;
                continue;
            }
            if (!EnvironmentScope.visible(testCase.getEnvironments(), environmentName)) {
                skippedEnvironment++;
                continue;
            }
            String testName = StringUtils.defaultIfBlank(testCase.getTestName(), "Untitled case");
            if (StringUtils.isBlank(testCase.getTestName())) {
                warnings.add("Case " + testCase.getId() + " is missing a test name.");
            }
            for (String placeholder : CaseVariables.placeholderNames(testCase)) {
                if (!availableExtracts.contains(placeholder)) {
                    warnings.add("Case '" + testName + "' uses {{" + placeholder
                            + "}} before any prior case in chain order extracts it.");
                }
            }
            availableExtracts.addAll(CaseVariables.producedNames(testCase.getExtracts()));
            executionOrder.add(new ValidatePlanCaseEntry(
                    testCase.getId(), testName, testCase.getMethod(), testCase.getEndpoint()));
            runnableCount++;
        }
        if (skippedDraft > 0) {
            warnings.add(skippedDraft + " draft case" + (skippedDraft == 1 ? " is" : "s are")
                    + " excluded from Run plan and export.");
        }
        if (runnableCount == 0) {
            warnings.add("No published cases run in this environment.");
        }
        boolean ready = runnableCount > 0 && warnings.stream().noneMatch(line -> !line.contains("draft case"));
        return new ValidatePlanResult(request.specId(), request.planId(), runnableCount,
                skippedDisabled, skippedDraft, skippedEnvironment, ready, executionOrder, warnings);
    }

    public CollectionExport exportCollection(ExportRequest request) {
        if (request == null || StringUtils.isBlank(request.specId())) {
            throw new IllegalArgumentException("specId is required to export a collection");
        }
        specCatalogService.requireSpec(request.specId());
        String planId = resolvePlanId(request.specId(), request.planId());
        List<StudioTestCase> storedCases = studioStorage.listTestCases(request.specId(), planId, null);
        String environmentName = requireEnvironmentNameForScopedCases(
                request.specId(), request.environmentId(), storedCases, "export this collection");
        exportableCases(environmentName, storedCases);
        CollectionExport exported = CollectionExporter.export(studioStorage, request.specId(), planId, environmentName);
        log.info("Prepared collection {} ({} cases, {} files)", exported.fileName(), exported.caseCount(),
                exported.fileCount());
        auditService.recordExported(request.specId(), "Collection", exported.fileName(), exported.caseCount());
        return exported;
    }

    public CollectionImportResult importCollection(byte[] bytes, String fileName, String specId) {
        return importCollection(bytes, fileName, specId, null);
    }

    public CollectionImportResult importCollection(byte[] bytes, String fileName, String specId, String environmentId) {
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("Collection JSON or zip is required");
        }
        if (StringUtils.isNotBlank(specId)) {
            specCatalogService.requireSpec(specId);
        }
        String environmentName = environmentName(specId, environmentId);
        CollectionImportResult imported = CollectionImporter.importInto(
                studioStorage, bytes, fileName, specId, environmentName);
        auditService.recordImported(imported.specId(), "Collection", fileName,
                "plan " + imported.planName() + (environmentName == null ? "" : ", environment " + environmentName)
                        + ": " + imported.createdCases() + " created, " + imported.updatedCases() + " updated");
        log.info("Imported collection into spec {} plan {} (created={}, updated={}, files={})",
                imported.specName(), imported.planName(), imported.createdCases(), imported.updatedCases(),
                imported.importedFiles());
        return imported;
    }

    public EnvironmentExport exportEnvironment(ExportEnvironmentRequest request) {
        if (request == null || StringUtils.isBlank(request.specId())) {
            throw new IllegalArgumentException("specId is required to export an environment");
        }
        if (StringUtils.isBlank(request.environmentId())) {
            throw new IllegalArgumentException("environmentId is required to export an environment");
        }
        StoredEnvironment stored = requireEnvironment(request.specId(), request.environmentId());
        var spec = studioStorage.findSpec(request.specId())
                .orElseThrow(() -> new NoSuchElementException("Spec not found: " + request.specId()));
        // Production safety travels with the file: api-automation makes no call to SpecPact (PRODUCTION_SAFETY.md §4.8).
        var safety = safetyPolicies == null ? null : safetyPolicies.exportBlock(stored).orElse(null);
        EnvironmentExport exported = EnvironmentExporter.export(spec, stored, loadGlobalVariables(), safety);
        log.info("Prepared environment {} for spec {}", exported.fileName(), spec.getName());
        auditService.recordExported(request.specId(), "Environment", exported.fileName(), 1);
        return exported;
    }

    public EnvironmentImportResult importEnvironment(byte[] bytes, String specId, boolean apply) {
        if (StringUtils.isBlank(specId)) {
            throw new IllegalArgumentException("specId is required to import an environment");
        }
        specCatalogService.requireSpec(specId);
        StoredEnvironment stored = EnvironmentImporter.importInto(studioStorage, specId, bytes);
        EnvironmentSummary summary = EnvironmentMapper.toSummary(stored);
        boolean created = stored.getCreatedAt() != null && stored.getUpdatedAt() != null
                && stored.getCreatedAt().equals(stored.getUpdatedAt());
        boolean applied = false;
        if (apply && StringUtils.isNotBlank(summary.baseUrl())) {
            specCatalogService.rename(specId, new SaveSpecRequest(null, null, summary.baseUrl(), null, null));
            applied = true;
        }
        auditService.recordImported(specId, "Environment", summary.name(), created ? "created" : "updated");
        log.info("Imported environment {} into spec {} (applied={})", summary.name(), specId, applied);
        return new EnvironmentImportResult(specId, stored.getId(), summary.name(), summary.baseUrl(), applied, created);
    }

    /** Card details for the home page; ids that are not specs in this workspace are skipped. */
    public List<SpecActivityView> specActivity(List<String> specIds) {
        List<SpecActivityView> views = new ArrayList<>();
        if (specIds == null) {
            return views;
        }
        for (String specId : new LinkedHashSet<>(specIds)) {
            if (views.size() >= MAX_ACTIVITY_SPECS) {
                break;
            }
            if (StringUtils.isBlank(specId) || studioStorage.findSpec(specId.trim()).isEmpty()) {
                continue;
            }
            String id = specId.trim();
            List<RunView> runs = runHistoryService.list(id, null, null, null, null, null, 1);
            List<RunView> planRuns = runHistoryService.list(id, null, null, null, null, "plan", 1);
            views.add(new SpecActivityView(
                    id,
                    studioStorage.countTestCases(id),
                    studioStorage.listEnvironments(id).size(),
                    runs.isEmpty() ? null : runs.get(0),
                    planRuns.isEmpty() ? null : planRuns.get(0)));
        }
        return views;
    }

    public List<EnvironmentSummary> listEnvironments(String specId) {
        specCatalogService.requireSpec(specId);
        List<StoredEnvironment> stored = studioStorage.listEnvironments(specId);
        if (stored.isEmpty()) {
            var spec = studioStorage.findSpec(specId)
                    .orElseThrow(() -> new NoSuchElementException("Spec not found: " + specId));
            saveEnvironmentDocument(specId, EnvironmentMapper.fromSpec(spec, EnvironmentMapper.DEFAULT_ENVIRONMENT_NAME, "NONE"));
            stored = studioStorage.listEnvironments(specId);
        }
        return stored.stream()
                .map(EnvironmentMapper::toSummary)
                .toList();
    }

    public EnvironmentSummary getEnvironment(String specId, String environmentId) {
        return EnvironmentMapper.toSummary(requireEnvironment(specId, environmentId));
    }

    public EnvironmentSummary createEnvironment(String specId, SaveEnvironmentRequest request) {
        specCatalogService.requireSpec(specId);
        String name = requireEnvironmentName(request == null ? null : request.name(), null);
        rejectDuplicateEnvironmentName(specId, name, null);
        String baseUrl = request == null ? null : request.baseUrl();
        if (StringUtils.isBlank(baseUrl)) {
            throw new IllegalArgumentException("Base URL is required");
        }
        requireHttpBaseUrl(baseUrl);
        StoredEnvironment stored = saveEnvironmentDocument(specId,
                EnvironmentMapper.fromInputs(name, baseUrl, request.authType(), request.variables(),
                        request.network()));
        log.info("Created environment {} for spec {}", stored.getName(), specId);
        return EnvironmentMapper.toSummary(stored);
    }

    public EnvironmentSummary updateEnvironment(String specId, String environmentId, SaveEnvironmentRequest request) {
        StoredEnvironment stored = requireEnvironment(specId, environmentId);
        String name = requireEnvironmentName(request == null ? null : request.name(), stored.getName());
        rejectDuplicateEnvironmentName(specId, name, environmentId);
        if (request != null && StringUtils.isNotBlank(request.baseUrl())) {
            requireHttpBaseUrl(request.baseUrl());
        }
        StudioEnvironment existing = CollectionDocuments.parseEnvironment(stored.getDocumentJson());
        StudioEnvironment merged = EnvironmentMapper.merge(existing, name,
                request == null ? null : request.baseUrl(),
                request == null ? null : request.authType(),
                request == null ? null : request.variables(),
                request == null ? null : request.network());
        SecretNameRules.requireForEnvironment(studioStorage, specId,
                existing == null ? List.of() : existing.variableList(), merged.variableList());
        stored.setName(merged.name());
        stored.setDocumentJson(CollectionDocuments.toJson(merged));
        // Cases link to the environment by ID, so they follow a rename without being saved again.
        studioStorage.saveEnvironment(stored);
        log.info("Updated environment {} for spec {}", stored.getName(), specId);
        return EnvironmentMapper.toSummary(stored);
    }

    public EnvironmentSummary duplicateEnvironment(String specId, String environmentId) {
        StoredEnvironment stored = requireEnvironment(specId, environmentId);
        StudioEnvironment existing = CollectionDocuments.parseEnvironment(stored.getDocumentJson());
        String copyName = EnvironmentMapper.copyName(existing.name(),
                candidate -> studioStorage.findEnvironmentByName(specId, candidate).isPresent());
        StudioEnvironment copy = EnvironmentMapper.merge(existing, copyName, EnvironmentMapper.baseUrl(existing),
                EnvironmentMapper.authType(existing), null, existing == null ? null : existing.network());
        StoredEnvironment created = saveEnvironmentDocument(specId, copy);
        if (stored.isProtectedEnvironment()) {
            // A copy of a protected environment must not be a way around production safety.
            studioStorage.setEnvironmentProtected(created.getId(), true);
            created.setProtectedEnvironment(true);
        }
        int copied = 0;
        for (StudioTestCase testCase : studioStorage.listTestCases(specId, null, null)) {
            List<String> names = EnvironmentScope.normalize(testCase.getEnvironments());
            if (names == null || names.size() != 1 || !EnvironmentScope.matchesIgnoreCase(names.get(0), existing.name())) {
                continue;
            }
            duplicate(testCase.getId(), new CopyEnvironmentOverlayRequest(environmentId, created.getId()));
            copied++;
        }
        log.info("Duplicated environment {} to {} for spec {} ({} cases)",
                existing.name(), copy.name(), specId, copied);
        return EnvironmentMapper.toSummary(created);
    }

    public EnvironmentImportResult applyEnvironment(String specId, String environmentId) {
        specCatalogService.requireSpec(specId);
        StoredEnvironment stored = studioStorage.findEnvironment(environmentId)
                .orElseThrow(() -> new NoSuchElementException("Environment not found: " + environmentId));
        if (!specId.equals(stored.getSpecId())) {
            throw new NoSuchElementException("Environment not found: " + environmentId);
        }
        EnvironmentSummary summary = EnvironmentMapper.toSummary(stored);
        if (StringUtils.isBlank(summary.baseUrl())) {
            throw new IllegalArgumentException("Environment '" + summary.name() + "' has no values.baseUrl");
        }
        specCatalogService.rename(specId, new SaveSpecRequest(null, null, summary.baseUrl(), null, null));
        return new EnvironmentImportResult(specId, stored.getId(), summary.name(), summary.baseUrl(), true, false);
    }

    public void deleteEnvironment(String specId, String environmentId) {
        specCatalogService.requireSpec(specId);
        StoredEnvironment stored = studioStorage.findEnvironment(environmentId)
                .orElseThrow(() -> new NoSuchElementException("Environment not found: " + environmentId));
        if (!specId.equals(stored.getSpecId())) {
            throw new NoSuchElementException("Environment not found: " + environmentId);
        }
        // Deleting the last environment would also delete every case that belongs only to it, and leave nothing to run in.
        if (studioStorage.listEnvironments(specId).size() <= 1) {
            throw new IllegalArgumentException("A collection needs at least one environment. Add another environment "
                    + "before deleting " + StringUtils.defaultIfBlank(stored.getName(), "this one") + ".");
        }
        StudioEnvironment environment = CollectionDocuments.parseEnvironment(stored.getDocumentJson());
        String name = environment == null ? null : environment.name();
        if (StringUtils.isBlank(name)) {
            studioStorage.deleteEnvironment(environmentId);
            return;
        }
        for (StudioTestCase testCase : new ArrayList<>(studioStorage.listTestCases(specId, null, null))) {
            List<String> names = testCase.getEnvironments();
            if (names == null || names.isEmpty()) {
                continue;
            }
            boolean onlyThis = names.size() == 1 && EnvironmentScope.matchesIgnoreCase(names.get(0), name);
            if (onlyThis) {
                delete(testCase.getId());
                continue;
            }
            List<String> remaining = names.stream()
                    .filter(item -> !EnvironmentScope.matchesIgnoreCase(item, name))
                    .toList();
            if (remaining.size() != names.size()) {
                testCase.setEnvironments(EnvironmentScope.normalize(remaining));
                studioStorage.saveTestCase(testCase);
            }
        }
        // Last: the cases above still need this environment's links to know which ones it holds.
        studioStorage.deleteEnvironment(environmentId);
    }

    private StoredEnvironment requireEnvironment(String specId, String environmentId) {
        specCatalogService.requireSpec(specId);
        StoredEnvironment stored = studioStorage.findEnvironment(environmentId)
                .orElseThrow(() -> new NoSuchElementException("Environment not found: " + environmentId));
        if (!specId.equals(stored.getSpecId())) {
            throw new NoSuchElementException("Environment not found: " + environmentId);
        }
        return stored;
    }

    private StoredEnvironment saveEnvironmentDocument(String specId, StudioEnvironment environment) {
        return EnvironmentExporter.upsert(studioStorage, specId, environment);
    }

    private static String requireEnvironmentName(String name, String previous) {
        String trimmed = StringUtils.trimToNull(name);
        if (trimmed == null) {
            throw new IllegalArgumentException("Environment name is required");
        }
        return InputRules.limitedName("Environment name", trimmed, InputRules.MAX_ENVIRONMENT_NAME, previous);
    }

    /** Delegates kept for the existing callers; the rules live in {@link InputRules}. */
    static void requireHttpBaseUrl(String baseUrl) {
        InputRules.requireHttpBaseUrl("Base URL", baseUrl);
    }

    static final int MAX_NAME_LENGTH = InputRules.MAX_NAME_LENGTH;
    static final int MAX_GROUP_LENGTH = InputRules.MAX_GROUP_LENGTH;
    static final long MAX_RESPONSE_TIME_MS = InputRules.MAX_RESPONSE_TIME_MS;

    static String limitedText(String label, String value, int max) {
        return InputRules.limitedText(label, value, max);
    }

    private void rejectDuplicateEnvironmentName(String specId, String name, String excludeId) {
        studioStorage.findEnvironmentByName(specId, name).ifPresent(existing -> {
            if (excludeId == null || !excludeId.equals(existing.getId())) {
                throw new IllegalArgumentException("An environment named '" + name + "' already exists in this collection");
            }
        });
    }

    public String storageType() {
        return datasourceSettings.storageType();
    }

    public Map<String, String> runtimeConfig() {
        Map<String, String> config = new LinkedHashMap<>();
        config.put("loginRequired", String.valueOf(properties.isAuthEnabled()));
        config.put("plansEnabled", String.valueOf(properties.isBillingEnabled()));
        config.put("authProvider", properties.resolvedAuthProvider());
        config.put("passwordMinLength", String.valueOf(
                com.tx.api.test.generator.studio.tenant.PasswordPolicy.MIN_LENGTH));
        config.put("passwordRule", com.tx.api.test.generator.studio.tenant.PasswordPolicy.RULE);
        config.put("redisCacheEnabled", String.valueOf(properties.getCache().getRedis().isEnabled()));
        config.put("redisCacheStatus", cacheDiagnostics.status().name().toLowerCase(Locale.ROOT));
        config.put("redisCacheDetail", cacheDiagnostics.detail());
        config.put("dynamicVariables", String.join(",", DynamicVariables.NAMES));
        config.put("nameLimits", InputRules.nameLimitsConfig());
        config.put("oidcEnabled", String.valueOf(properties.isOidcEnabled()));
        config.put("oidcAllowRegistration", String.valueOf(properties.getAuth().getOidc().isAllowRegistration()));
        config.put("githubEnabled", String.valueOf(properties.isGithubEnabled()));
        config.put("githubAllowRegistration", String.valueOf(properties.getAuth().getGithub().isAllowRegistration()));
        return config;
    }

    public RequestFileView saveRequestFile(String caseId, MultipartFile upload) throws IOException {
        return saveRequestFile(caseId, upload, null);
    }

    public RequestFileView saveRequestFile(String caseId, MultipartFile upload, String partName)
            throws IOException {
        if (upload == null || upload.isEmpty()) {
            throw new IllegalArgumentException("A file is required");
        }
        if (upload.getSize() > MAX_REQUEST_FILE_BYTES) {
            throw new IllegalArgumentException("File is larger than 20MB");
        }
        StudioTestCase testCase = requireCase(caseId);
        boolean published = !CaseLifecycle.isDraft(testCase);
        StudioRequestFile file = new StudioRequestFile();
        file.setFileId(UUID.randomUUID().toString());
        file.setTestCaseId(testCase.getId());
        file.setFileName(originalFileName(upload.getOriginalFilename()));
        file.setContentType(StringUtils.defaultIfBlank(upload.getContentType(), "application/octet-stream"));
        byte[] content = upload.getBytes();
        file.setContent(content);
        file.setSizeBytes(content.length);
        file.setCreatedAt(Instant.now());
        studioStorage.saveRequestFile(file);
        if (published) {
            // The file only reaches the case when draft changes referring to it are published.
            return toFileView(file, testCase.getUpdatedAt(), testCase.getRevision());
        }
        Object body = RequestFileSupport.putFileRef(testCase.getRequestBody(), partName, file);
        testCase.setRequestBody(body);
        if (!RequestFileSupport.isMultipartContentType(testCase.getContentType())) {
            testCase.setContentType("MULTIPART");
        }
        studioStorage.saveTestCase(testCase);
        bindCaseFiles(testCase, body);
        StudioTestCase persisted = requireCase(caseId);
        auditService.recordCaseUpdated(persisted);
        return toFileView(file, persisted.getUpdatedAt(), persisted.getRevision());
    }

    public StudioRequestFile requireRequestFile(String caseId, String fileId) {
        requireCase(caseId);
        return studioStorage.findRequestFile(caseId, fileId)
                .orElseThrow(() -> new NoSuchElementException("Request file not found: " + fileId));
    }

    private void apply(StudioTestCase testCase, SaveTestDataRequest request, boolean creating) {
        if (request == null || StringUtils.isBlank(request.specId()) || StringUtils.isBlank(request.operationKey())) {
            throw new IllegalArgumentException("specId and operationKey are required");
        }
        LoadedSpec spec = specCatalogService.requireSpec(request.specId());
        OperationPage operation = spec.getOperation(request.operationKey());
        if (operation == null) {
            throw new NoSuchElementException("Operation not found: " + request.operationKey());
        }

        Map<String, String> pathParams = copyMap(request.pathParams());
        Map<String, String> queryParams = copyMap(request.queryParams());
        Map<String, String> headers = copyMap(request.headers());
        Map<String, String> cookieParams = copyMap(request.cookieParams());
        String headerProblem = HeaderRules.firstProblem(headers);
        if (headerProblem != null) {
            throw new IllegalArgumentException(StringUtils.capitalize(headerProblem));
        }
        // Refuse what the editor refuses instead of quietly reading it as a default (strict, none, Y).
        CaseRules.requireResponseMatch(request.responseMatch());
        CaseRules.requireAuthType(request.auth());

        testCase.setSpecId(request.specId());
        testCase.setPlanId(resolvePlanId(request.specId(), request.planId()));
        testCase.setOperationKey(request.operationKey());
        testCase.setTestName(limitedText("Test name", StringUtils.defaultIfBlank(request.testName(), operation.summary()),
                MAX_NAME_LENGTH));
        testCase.setMethod(operation.method());
        testCase.setRawPath(operation.rawPath());
        testCase.setEndpoint(buildEndpoint(operation.rawPath(), pathParams));
        if (StringUtils.isNotBlank(request.baseUrl())) {
            InputRules.requireHttpBaseUrl("Server URL", request.baseUrl());
        }
        testCase.setBaseUrl(StringUtils.defaultIfBlank(request.baseUrl(), spec.getBaseUrl()));
        Object requestBody = request.requestBody();
        String contentType = StringUtils.defaultIfBlank(request.contentType(),
                operation.defaults() == null ? NA : operation.defaults().contentType());
        if (XmlPayloadSupport.isXml(contentType) && requestBody != null) {
            Map<String, Object> schema = operation.requestBody() == null || operation.requestBody().jsonSchema() == null
                    ? Map.of()
                    : operation.requestBody().jsonSchema();
            requestBody = XmlPayloadSupport.toXml(requestBody, schema);
        }
        testCase.setRequestBody(requestBody);
        if (RequestFileSupport.hasFileRefs(requestBody)
                && (StringUtils.isBlank(contentType)
                || NA.equalsIgnoreCase(contentType)
                || "JSON".equalsIgnoreCase(contentType))) {
            contentType = "MULTIPART";
        }
        testCase.setContentType(contentType);
        testCase.setPathParams(pathParams);
        testCase.setQueryParams(queryParams);
        testCase.setHeaders(headers);
        testCase.setCookieParams(cookieParams);
        if (operation.response() != null) {
            testCase.setResponseType(StringUtils.defaultIfBlank(request.responseType(), operation.response().responseType()));
            testCase.setStatusCode(request.statusCode() == null ? operation.response().statusCode() : request.statusCode());
            // The documented schema is for its own status; a case expecting another (such as a 404) keeps none.
            testCase.setResponseJsonSchema(testCase.getStatusCode() == operation.response().statusCode()
                    ? operation.response().jsonSchema() : null);
            testCase.setJsonPathAssertions(StringUtils.defaultIfBlank(request.jsonPathAssertions(), NA));
        } else if (creating) {
            testCase.setStatusCode(request.statusCode() == null ? 200 : request.statusCode());
            testCase.setResponseType(StringUtils.defaultIfBlank(request.responseType(), "NONE"));
            testCase.setJsonPathAssertions(StringUtils.defaultIfBlank(request.jsonPathAssertions(), NA));
        }
        if (request.statusCode() != null) {
            testCase.setStatusCode(request.statusCode());
        }
        if (StringUtils.isNotBlank(request.responseType())) {
            testCase.setResponseType(request.responseType());
        }
        testCase.setExpectedResponse(StringUtils.defaultIfBlank(request.expectedResponse(), NA));
        if (creating || request.responseMatch() != null) {
            testCase.setResponseMatch(JsonBodyMatcher.normalize(request.responseMatch()));
        }
        if (creating || request.ignoreFields() != null) {
            for (String path : JsonBodyMatcher.ignorePaths(request.ignoreFields())) {
                String problem = JsonPathEvaluator.ignoreFieldProblem(path);
                if (problem != null) {
                    throw new IllegalArgumentException(problem);
                }
            }
            testCase.setIgnoreFields(JsonBodyMatcher.normalizeIgnoreFields(request.ignoreFields()));
        }
        if (creating || request.auth() != null) {
            testCase.setAuth(CaseAuth.normalize(request.auth()));
        }
        if (creating || request.dataRows() != null) {
            testCase.setDataRows(DataRows.normalize(request.dataRows()));
        }
        testCase.setEnabled(CaseRules.enabledFlag(request.enabled()));
        if (creating) {
            testCase.setLifecycle(CaseLifecycle.normalizeOr(request.lifecycle(), CaseLifecycle.DRAFT));
        } else if (StringUtils.isNotBlank(request.lifecycle())) {
            testCase.setLifecycle(CaseLifecycle.normalize(request.lifecycle()));
        } else if (StringUtils.isBlank(testCase.getLifecycle())) {
            testCase.setLifecycle(CaseLifecycle.READY);
        }
        // A group typed on the case is kept short; one that defaults to the API's tag, or was stored before, only
        // has to fit the column.
        String typedGroup = StringUtils.trimToNull(request.testGroup());
        if (typedGroup != null) {
            InputRules.limitedName("Group", typedGroup, InputRules.MAX_GROUP, testCase.getTestGroup());
        }
        testCase.setTestGroup(limitedText("Group", StringUtils.defaultIfBlank(request.testGroup(), operation.tag()),
                MAX_GROUP_LENGTH));
        if (StringUtils.isNotBlank(request.jsonPathAssertions())) {
            testCase.setJsonPathAssertions(request.jsonPathAssertions());
        }
        testCase.setExtracts(StringUtils.defaultIfBlank(request.extracts(), NA));
        if (request.maxResponseTimeMs() != null
                && (request.maxResponseTimeMs() < 1 || request.maxResponseTimeMs() > MAX_RESPONSE_TIME_MS)) {
            throw new IllegalArgumentException("Max response time must be from 1 to " + MAX_RESPONSE_TIME_MS
                    + " milliseconds");
        }
        testCase.setMaxResponseTimeMs(request.maxResponseTimeMs() == null ? 3000L : request.maxResponseTimeMs());
        testCase.setEnvironments(membershipFor(request.specId(), request.environmentId(), request.environments()));
        CaseRules.requireStorable(testCase);
    }

    private TestCaseView toView(StudioTestCase testCase) {
        return toView(testCase, (StudioEnvironment) null);
    }

    private TestCaseView toView(StudioTestCase testCase, String environmentId) {
        return toView(testCase, loadEnvironment(testCase == null ? null : testCase.getSpecId(), environmentId));
    }

    private TestCaseView toView(StudioTestCase testCase, StudioEnvironment environment) {
        StudioCaseDraft draft = testCase == null || CaseLifecycle.isDraft(testCase) ? null
                : studioStorage.findCaseDraft(testCase.getId()).orElse(null);
        return toView(testCase, environment, draft);
    }

    private TestCaseView toView(StudioTestCase testCase, StudioEnvironment environment, StudioCaseDraft draft) {
        return publishedView(testCase, environment, draft != null, draft == null ? null : draftView(testCase, draft));
    }

    /** What the editor shows for a case with draft changes; null if they no longer apply, say to a removed operation. */
    private TestCaseView draftView(StudioTestCase testCase, StudioCaseDraft draft) {
        try {
            StudioTestCase preview = EnvironmentOverlay.copy(testCase);
            apply(preview, CaseDraftDocument.read(draft.getDocumentJson()), false);
            preview.setId(testCase.getId());
            preview.setEnabled(testCase.getEnabled());
            preview.setLifecycle(testCase.getLifecycle());
            preview.setUpdatedAt(draft.getUpdatedAt());
            preview.setUpdatedByLabel(draft.getUpdatedByLabel());
            preview.setRevision(draft.getRevision());
            return publishedView(preview, null, true, null);
        } catch (IllegalArgumentException | IllegalStateException | NoSuchElementException exception) {
            log.warn("Draft changes to case {} could not be shown: {}", testCase.getId(), exception.getMessage());
            return null;
        }
    }

    private TestCaseView publishedView(StudioTestCase testCase, StudioEnvironment environment, boolean hasDraft,
                                       TestCaseView draft) {
        boolean hasOverlay = environment != null && EnvironmentOverlay.hasOverlay(environment, testCase.getId());
        StudioTestCase view = hasOverlay
                ? EnvironmentOverlay.merge(testCase, environment.caseOverlays().get(testCase.getId()))
                : testCase;
        return new TestCaseView(
                view.getId(),
                view.getSpecId(),
                view.getPlanId(),
                view.getOperationKey(),
                view.getTestName(),
                view.getMethod(),
                view.getRawPath(),
                view.getEndpoint(),
                view.getBaseUrl(),
                view.getContentType(),
                view.getPathParams(),
                view.getQueryParams(),
                view.getHeaders(),
                view.getCookieParams(),
                view.getRequestBody(),
                view.getStatusCode(),
                view.getResponseType(),
                view.getExpectedResponse(),
                StringUtils.defaultIfBlank(JsonBodyMatcher.normalize(view.getResponseMatch()), JsonBodyMatcher.STRICT),
                view.getIgnoreFields(),
                DataRows.toList(view.getDataRows()),
                view.getAuth(),
                view.getEnabled(),
                CaseLifecycle.normalizeOr(view.getLifecycle(), CaseLifecycle.READY),
                view.getTestGroup(),
                view.getJsonPathAssertions(),
                view.getExtracts(),
                view.getMaxResponseTimeMs(),
                hasOverlay,
                testCase.getEnvironments(),
                testCase.getCreatedAt(),
                testCase.getUpdatedAt(),
                testCase.getCreatedByLabel(),
                testCase.getUpdatedByLabel(),
                testCase.getRevision(),
                hasDraft,
                draft
        );
    }

    public TestCaseView duplicate(String caseId, CopyEnvironmentOverlayRequest request) {
        if (request == null || StringUtils.isBlank(request.toEnvironmentId())) {
            throw new IllegalArgumentException("toEnvironmentId is required");
        }
        StudioTestCase source = applyOverlay(requireCase(caseId), request.fromEnvironmentId());
        StoredEnvironment targetStored = requireEnvironment(source.getSpecId(), request.toEnvironmentId());
        StudioEnvironment target = CollectionDocuments.parseEnvironment(targetStored.getDocumentJson());
        StudioTestCase copy = EnvironmentOverlay.copy(source);
        copy.setId(UUID.randomUUID().toString());
        copy.setLifecycle(CaseLifecycle.DRAFT);
        copy.setEnvironments(EnvironmentScope.normalize(List.of(target.name())));
        List<StudioRequestFile> files = new ArrayList<>();
        copy.setRequestBody(copyRequestFiles(source.getId(), copy.getId(), source.getRequestBody(), files));
        RequestFileSupport.stampTestCaseId(copy.getRequestBody(), copy.getId());
        // A file belongs to a stored case, so the copy comes first.
        studioStorage.saveTestCase(copy);
        files.forEach(studioStorage::saveRequestFile);
        bindCaseFiles(copy);
        auditService.recordCaseCreated(copy);
        return toView(copy, request.toEnvironmentId());
    }

    private List<StudioTestCase> exportableCases(String environmentName, List<StudioTestCase> storedCases) {
        List<StudioTestCase> visible = storedCases.stream()
                .filter(testCase -> EnvironmentScope.visible(testCase.getEnvironments(), environmentName))
                .toList();
        List<StudioTestCase> cases = visible.stream().filter(CaseLifecycle::isExportable).toList();
        if (!cases.isEmpty()) {
            return cases;
        }
        if (visible.stream().anyMatch(testCase -> !CaseLifecycle.isDraft(testCase))) {
            throw new IllegalStateException("Published cases are disabled and were left out of the export");
        }
        throw new IllegalStateException(environmentName == null
                ? "No published test cases have been saved for this plan yet"
                : "No published test cases in environment '" + environmentName + "' for this plan");
    }

    private void auditPublished(StudioTestCase testCase, boolean wasDraftOrNew) {
        if (wasDraftOrNew && testCase != null && !CaseLifecycle.isDraft(testCase)) {
            auditService.recordPublished(testCase);
        }
    }

    private void saveOverlay(StudioTestCase testCase, SaveTestDataRequest request) {
        if (testCase == null || request == null || StringUtils.isBlank(request.environmentId())) {
            return;
        }
        clearOverlay(testCase.getSpecId(), request.environmentId(), testCase.getId());
    }

    private static String resolveRunEnvironmentId(RunTestRequest request) {
        if (request == null) {
            return null;
        }
        if (StringUtils.isNotBlank(request.environmentId())) {
            return request.environmentId();
        }
        return request.testCase() == null ? null : request.testCase().environmentId();
    }

    private StudioTestCase withLiveResponseSchema(StudioTestCase testCase) {
        if (testCase == null || StringUtils.isBlank(testCase.getSpecId())) {
            return testCase;
        }
        try {
            ResponseSchemaOracle.apply(testCase, specCatalogService.requireSpec(testCase.getSpecId()));
        } catch (NoSuchElementException ignored) {
            log.info("Spec {} is missing; case {} keeps its stored response schema",
                    testCase.getSpecId(), testCase.getId());
        }
        return testCase;
    }

    private StudioTestCase applyOverlay(StudioTestCase testCase, String environmentId) {
        StudioEnvironmentCaseOverlay overlay = overlayOf(
                testCase == null ? null : testCase.getSpecId(), environmentId,
                testCase == null ? null : testCase.getId());
        return overlay == null ? testCase : EnvironmentOverlay.merge(testCase, overlay);
    }

    private StudioEnvironmentCaseOverlay overlayOf(String specId, String environmentId, String caseId) {
        StudioEnvironment environment = loadEnvironment(specId, environmentId);
        if (environment == null || StringUtils.isBlank(caseId)) {
            return null;
        }
        return environment.caseOverlays().get(caseId);
    }

    public GlobalVariables getGlobalVariables() {
        return new GlobalVariables(new ArrayList<>(loadGlobalVariables()));
    }

    public GlobalVariables saveGlobalVariables(GlobalVariables request) {
        List<StudioVariable> variables = StudioVariables.normalize(
                request == null ? null : request.variables(), "Global");
        SecretNameRules.requireForGlobals(studioStorage, loadGlobalVariables(), variables);
        studioStorage.saveGlobalVariables(JSON.toJson(new GlobalVariables(variables)));
        log.info("Saved {} global variables", variables.size());
        return new GlobalVariables(variables);
    }

    public CollectionVariables getCollectionVariables(String specId) {
        specCatalogService.requireSpec(specId);
        return new CollectionVariables(new ArrayList<>(loadCollectionVariables(specId)));
    }

    public CollectionVariables saveCollectionVariables(String specId, CollectionVariables request) {
        specCatalogService.requireSpec(specId);
        List<StudioVariable> variables = StudioVariables.normalize(
                request == null ? null : request.variables(), "Collection");
        SecretNameRules.requireForCollection(studioStorage, specId, loadCollectionVariables(specId), variables);
        studioStorage.saveCollectionVariables(specId, StudioVariables.toDocument(variables));
        log.info("Saved {} collection variables for spec {}", variables.size(), specId);
        return new CollectionVariables(variables);
    }

    public SharedSettings getSharedSettings(String specId) {
        specCatalogService.requireSpec(specId);
        return loadSharedSettings(specId);
    }

    public SharedSettings saveSharedSettings(String specId, SharedSettings request) {
        specCatalogService.requireSpec(specId);
        SharedSettings settings = SharedSettings.normalize(request);
        studioStorage.saveCollectionSettings(specId, settings.toDocument());
        log.info("Saved shared settings for spec {} ({} groups)", specId, settings.groupMap().size());
        return settings;
    }

    private SharedSettings loadSharedSettings(String specId) {
        if (StringUtils.isBlank(specId)) {
            return SharedSettings.empty();
        }
        return studioStorage.findCollectionSettings(specId).map(SharedSettings::fromDocument)
                .orElse(SharedSettings.empty());
    }

    /** The case with the auth and headers its collection and group hand down (see SharedSettings). */
    private StudioTestCase withShared(StudioTestCase testCase) {
        return testCase == null ? null : loadSharedSettings(testCase.getSpecId()).applyTo(testCase);
    }

    private List<StudioTestCase> withShared(String specId, List<StudioTestCase> cases) {
        SharedSettings settings = loadSharedSettings(specId);
        return settings.isEmpty() ? cases : cases.stream().map(settings::applyTo).toList();
    }

    private List<StudioVariable> loadCollectionVariables(String specId) {
        if (StringUtils.isBlank(specId)) {
            return List.of();
        }
        return studioStorage.findCollectionVariables(specId).map(StudioVariables::fromDocument).orElse(List.of());
    }

    private List<StudioVariable> loadGlobalVariables() {
        return studioStorage.findGlobalVariables()
                .filter(StringUtils::isNotBlank)
                .map(json -> JSON.fromJson(json, GlobalVariables.class))
                .map(GlobalVariables::variableList)
                .orElse(List.of());
    }

    private RunVariables runVariables(String specId, String environmentId, Map<String, String> secrets) {
        StudioEnvironment environment = loadEnvironment(specId, environmentId);
        return RunVariables.of(
                withSpecBaseUrl(specId, environment == null ? null : environment.values()),
                loadGlobalVariables(),
                loadCollectionVariables(specId),
                environment == null ? null : environment.variableList(),
                secrets);
    }

    /**
     * {{baseUrl}} falls back to the collection's base URL when the environment has none (or none is selected), so
     * cases saved with the placeholder still run.
     */
    private Map<String, String> withSpecBaseUrl(String specId, Map<String, String> values) {
        String specBaseUrl = StringUtils.isBlank(specId) ? null
                : studioStorage.findSpec(specId).map(stored -> stored.getBaseUrl()).orElse(null);
        return withBaseUrlFallback(values, specBaseUrl);
    }

    static Map<String, String> withBaseUrlFallback(Map<String, String> values, String specBaseUrl) {
        if (values != null && StringUtils.isNotBlank(values.get(CollectionFormat.BASE_URL_KEY))
                || StringUtils.isBlank(specBaseUrl)) {
            return values;
        }
        Map<String, String> merged = values == null ? new LinkedHashMap<>() : new LinkedHashMap<>(values);
        merged.put(CollectionFormat.BASE_URL_KEY, specBaseUrl.trim());
        return merged;
    }

    private Set<String> declaredSecretNames(String specId, String environmentId) {
        Set<String> names = new LinkedHashSet<>();
        for (String key : StudioVariables.secretKeys(loadGlobalVariables())) {
            names.add(key);
            names.add(CaseVariables.GLOBAL_PREFIX + key);
        }
        for (String key : StudioVariables.secretKeys(loadCollectionVariables(specId))) {
            names.add(key);
            names.add(CaseVariables.COLLECTION_PREFIX + key);
        }
        StudioEnvironment environment = loadEnvironment(specId, environmentId);
        if (environment != null) {
            for (String key : StudioVariables.secretKeys(environment.variableList())) {
                names.add(key);
                names.add(CaseVariables.ENV_PREFIX + key);
            }
        }
        return names;
    }

    /** The selected environment's connection settings for a run, or null (defaults). */
    private StudioEnvironmentNetwork network(String specId, String environmentId) {
        StudioEnvironment environment = loadEnvironment(specId, environmentId);
        return environment == null ? null : environment.network();
    }

    /** Uses the loaded environment, so a request cannot claim the allowlist of an environment outside its spec or tenant. */
    private OutboundUrlPolicy.Scope outboundScope(String specId, String environmentId) {
        StudioEnvironment environment = loadEnvironment(specId, environmentId);
        return environment == null
                ? OutboundUrlPolicy.Scope.NONE
                : new OutboundUrlPolicy.Scope(environmentId, environment.name());
    }

    private StudioEnvironment loadEnvironment(String specId, String environmentId) {
        if (StringUtils.isBlank(specId) || StringUtils.isBlank(environmentId)) {
            return null;
        }
        StoredEnvironment stored;
        try {
            stored = requireEnvironment(specId, environmentId);
        } catch (NoSuchElementException ignored) {
            return null;
        }
        return CollectionDocuments.parseEnvironment(stored.getDocumentJson());
    }

    private void upsertOverlay(String specId, String environmentId, String caseId,
                               StudioEnvironmentCaseOverlay overlay) {
        StoredEnvironment stored = requireEnvironment(specId, environmentId);
        StudioEnvironment environment = CollectionDocuments.parseEnvironment(stored.getDocumentJson());
        StudioEnvironment next = EnvironmentOverlay.withCase(environment, caseId, overlay);
        stored.setDocumentJson(CollectionDocuments.toJson(next));
        studioStorage.saveEnvironment(stored);
    }

    private void clearOverlay(String specId, String environmentId, String caseId) {
        if (StringUtils.isBlank(specId) || StringUtils.isBlank(environmentId) || StringUtils.isBlank(caseId)) {
            return;
        }
        StoredEnvironment stored;
        try {
            stored = requireEnvironment(specId, environmentId);
        } catch (NoSuchElementException ignored) {
            return;
        }
        StudioEnvironment environment = CollectionDocuments.parseEnvironment(stored.getDocumentJson());
        if (!EnvironmentOverlay.hasOverlay(environment, caseId)) {
            return;
        }
        stored.setDocumentJson(CollectionDocuments.toJson(EnvironmentOverlay.withoutCase(environment, caseId)));
        studioStorage.saveEnvironment(stored);
    }

    private List<String> membershipFor(String specId, String environmentId, List<String> fallback) {
        // A name that isn't an environment of the collection is refused, even when environmentId decides membership.
        List<String> named = EnvironmentScope.normalize(fallback);
        if (named != null) {
            for (String name : named) {
                if (studioStorage.findEnvironmentByName(specId, name).isEmpty()) {
                    throw new IllegalArgumentException("Environment '" + name + "' doesn't exist in this collection");
                }
            }
        }
        StudioEnvironment environment = loadEnvironment(specId, environmentId);
        if (environment != null && StringUtils.isNotBlank(environment.name())) {
            return EnvironmentScope.normalize(List.of(environment.name()));
        }
        return EnvironmentScope.normalize(fallback);
    }

    /** The body with new file IDs; adds the copies to store to {@code copies}. Files it doesn't use stay behind. */
    private Object copyRequestFiles(String fromCaseId, String toCaseId, Object body, List<StudioRequestFile> copies) {
        Map<String, String> oldToNew = new LinkedHashMap<>();
        for (String fileId : RequestFileSupport.fileIds(body)) {
            StudioRequestFile copy = studioStorage.findRequestFile(fromCaseId, fileId).orElse(null);
            if (copy == null) {
                continue;
            }
            String newId = UUID.randomUUID().toString();
            oldToNew.put(fileId, newId);
            StudioRequestFile stored = new StudioRequestFile();
            stored.setFileId(newId);
            stored.setTestCaseId(toCaseId);
            stored.setFileName(copy.getFileName());
            stored.setContentType(copy.getContentType());
            stored.setSizeBytes(copy.getSizeBytes());
            stored.setContent(copy.getContent());
            stored.setCreatedAt(Instant.now());
            copies.add(stored);
        }
        return RequestFileSupport.replaceFileIds(body, oldToNew, toCaseId);
    }

    private void removeOverlays(String specId, String caseId) {
        if (StringUtils.isBlank(specId) || StringUtils.isBlank(caseId)) {
            return;
        }
        for (StoredEnvironment stored : studioStorage.listEnvironments(specId)) {
            StudioEnvironment environment = CollectionDocuments.parseEnvironment(stored.getDocumentJson());
            if (!EnvironmentOverlay.hasOverlay(environment, caseId)) {
                continue;
            }
            stored.setDocumentJson(CollectionDocuments.toJson(EnvironmentOverlay.withoutCase(environment, caseId)));
            studioStorage.saveEnvironment(stored);
        }
    }

    private List<StudioTestPlan> ensureDefaultPlan(String specId) {
        List<StudioTestPlan> plans = new ArrayList<>(studioStorage.listPlans(specId));
        if (!plans.isEmpty()) {
            backfillOrphanCases(specId, plans.get(0));
            return plans;
        }
        StudioTestPlan plan = new StudioTestPlan();
        plan.setId(UUID.randomUUID().toString());
        plan.setSpecId(specId);
        plan.setName("Default");
        studioStorage.savePlan(plan);
        backfillOrphanCases(specId, plan);
        return studioStorage.listPlans(specId);
    }

    private void backfillOrphanCases(String specId, StudioTestPlan plan) {
        for (StudioTestCase testCase : studioStorage.listTestCases(specId, null, null)) {
            if (StringUtils.isBlank(testCase.getPlanId())) {
                testCase.setPlanId(plan.getId());
                studioStorage.saveTestCase(testCase);
            }
        }
    }

    private String resolvePlanId(String specId, String planId) {
        List<StudioTestPlan> plans = ensureDefaultPlan(specId);
        if (StringUtils.isNotBlank(planId)) {
            requirePlan(specId, planId);
            return planId;
        }
        return plans.get(0).getId();
    }

    private StudioTestPlan requirePlan(String specId, String planId) {
        if (StringUtils.isBlank(planId)) {
            throw new IllegalArgumentException("planId is required");
        }
        StudioTestPlan plan = studioStorage.findPlan(planId)
                .orElseThrow(() -> new NoSuchElementException("Test plan not found: " + planId));
        if (!specId.equals(plan.getSpecId())) {
            throw new IllegalArgumentException("Test plan does not belong to this spec");
        }
        return plan;
    }

    private String requirePlanName(String name, String previous) {
        if (StringUtils.isBlank(name)) {
            throw new IllegalArgumentException("Plan name is required");
        }
        return InputRules.limitedName("Plan name", name.trim(), InputRules.MAX_PLAN_NAME, previous);
    }

    private void rejectDuplicatePlanName(String specId, String name, String excludePlanId) {
        boolean duplicate = studioStorage.listPlans(specId).stream()
                .anyMatch(plan -> !plan.getId().equals(excludePlanId)
                        && name.equalsIgnoreCase(plan.getName()));
        if (duplicate) {
            throw new IllegalArgumentException("A plan named '" + name + "' already exists in this collection");
        }
    }

    private TestPlanView toPlanView(StudioTestPlan plan) {
        return new TestPlanView(plan.getId(), plan.getSpecId(), plan.getName(), plan.getDescription());
    }

    private StudioTestCase requireCase(String id) {
        return studioStorage.findTestCase(id)
                .orElseThrow(() -> new NoSuchElementException("Test case not found: " + id));
    }

    private String buildEndpoint(String rawPath, Map<String, String> pathParams) {
        String endpoint = rawPath;
        for (Map.Entry<String, String> entry : pathParams.entrySet()) {
            endpoint = endpoint.replace("{" + entry.getKey() + "}", StringUtils.defaultString(entry.getValue()));
        }
        return endpoint;
    }

    private Map<String, String> copyMap(Map<String, String> source) {
        Map<String, String> copy = new LinkedHashMap<>();
        if (source != null) {
            source.forEach((key, value) -> {
                if (StringUtils.isNotBlank(key) && value != null) {
                    copy.put(key, value);
                }
            });
        }
        return copy;
    }

    private String blankToNa(String value) {
        return StringUtils.isBlank(value) ? NA : value;
    }

    private RequestFileView toFileView(StudioRequestFile file) {
        return toFileView(file, null, null);
    }

    private RequestFileView toFileView(StudioRequestFile file, Instant caseUpdatedAt, Long caseRevision) {
        return new RequestFileView(
                file.getFileId(),
                file.getTestCaseId(),
                file.getFileName(),
                file.getContentType(),
                file.getSizeBytes(),
                file.getCreatedAt(),
                caseUpdatedAt,
                caseRevision
        );
    }

    private void bindCaseFiles(StudioTestCase testCase) {
        bindCaseFiles(testCase, null);
    }

    private void bindCaseFiles(StudioTestCase testCase, Object extraBody) {
        LinkedHashSet<String> ids = new LinkedHashSet<>(RequestFileSupport.fileIds(testCase.getRequestBody()));
        ids.addAll(RequestFileSupport.fileIds(extraBody));
        for (StudioRequestFile existing : studioStorage.listRequestFiles(testCase.getId())) {
            if (existing != null && StringUtils.isNotBlank(existing.getFileId())) {
                ids.add(existing.getFileId());
            }
        }
        studioStorage.assignRequestFiles(testCase.getId(), List.copyOf(ids));
    }

    private String environmentName(String specId, String environmentId) {
        StudioEnvironment environment = loadEnvironment(specId, environmentId);
        return environment == null ? null : environment.name();
    }

    private String requireEnvironmentNameForScopedCases(String specId, String environmentId,
                                                       List<StudioTestCase> cases, String action) {
        boolean scoped = cases != null && cases.stream()
                .anyMatch(testCase -> EnvironmentScope.assigned(testCase.getEnvironments()));
        String name = environmentName(specId, environmentId);
        if (scoped && StringUtils.isBlank(name)) {
            throw new IllegalArgumentException("environmentId is required to " + action);
        }
        return name;
    }

    private String originalFileName(String name) {
        String base = StringUtils.defaultIfBlank(name, "upload.bin").replace('\\', '/');
        int slash = base.lastIndexOf('/');
        if (slash >= 0) {
            base = base.substring(slash + 1);
        }
        return StringUtils.defaultIfBlank(base, "upload.bin");
    }

}
