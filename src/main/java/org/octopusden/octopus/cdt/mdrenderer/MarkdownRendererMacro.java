package org.octopusden.octopus.cdt.mdrenderer;

import com.atlassian.confluence.content.render.xhtml.ConversionContext;
import com.atlassian.confluence.content.render.xhtml.ConversionContextOutputType;
import com.atlassian.confluence.macro.DefaultImagePlaceholder;
import com.atlassian.confluence.macro.EditorImagePlaceholder;
import com.atlassian.confluence.macro.ImagePlaceholder;
import com.atlassian.confluence.macro.Macro;
import com.atlassian.confluence.util.HtmlUtil;
import com.atlassian.core.filters.ServletContextThreadLocal;
import org.octopusden.octopus.cdt.mdrenderer.git.GitMarkdownFetcher;
import org.octopusden.octopus.cdt.mdrenderer.git.RefSwitcher;
import org.octopusden.octopus.cdt.mdrenderer.parmspersistence.MarkdownRendererSettings;
import org.octopusden.octopus.cdt.mdrenderer.plainurl.PlainUrlMarkdownFetcher;
import org.octopusden.octopus.cdt.mdrenderer.renderingengine.IMarkdownFetcher;
import org.octopusden.octopus.cdt.mdrenderer.renderingengine.MarkdownRenderer;
import org.octopusden.octopus.cdt.mdrenderer.sourcedefinition.SourceProperties;
import org.octopusden.octopus.cdt.mdrenderer.subversion.SubversionMarkdownFetcher;

import javax.inject.Inject;
import javax.servlet.http.HttpServletRequest;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

public class MarkdownRendererMacro implements Macro, EditorImagePlaceholder {
    private static final String SOURCE_NAME_PARM = "sourceName";
    private static final String SOURCE_NAME_LABEL = "Source Name";
    private static final String SVN_COUNTRY_PARM = "svnCountry";
    private static final String SVN_COUNTRY_LABEL = "Client Country";
    private static final String PROJECT_KEY_PARM = "projectKey";
    private static final String PROJECT_KEY_LABEL = "Project Key/Client Code";
    private static final String MAIN_REPOSITORY_PARM = "mainRepository";
    private static final String MAIN_REPOSITORY_LABEL = "Main Repository";
    private static final String PATH_MD_FILE_PARM = "pathToMarkdownFile";
    private static final String PATH_MD_FILE_LABEL = "Path to Markdown File";
    private static final String BRANCH_PARM = "branch";
    private static final String REF_SWITCHER_PARM = "refSwitcher";
    private static final String REF_FILTER_PARM = "refFilter";
    private static final String HIDE_FILE_HEADERS_PARM = "hideFileHeaders";
    private static final String SVN_BRANCH_PATH_PARM = "svnBranchPath";
    private static final String PLAIN_URL_PARM = "plainUrl";
    private static final String PLAIN_URL_LABEL = "Plain URL";
    // each file costs a request to the git server on every page view, plus one per image in it
    private static final int DIRECTORY_FILES_LIMIT = 50;

    private final MarkdownRendererSettings markdownRendererSettings;
    // not final: tests shorten it to reach the time limit branches without waiting for the real one
    long directoryTimeoutMs = MarkdownRenderer.DIRECTORY_TIMEOUT_MS;

    @Inject
    public MarkdownRendererMacro(MarkdownRendererSettings markdownRendererSettings) {
        this.markdownRendererSettings = markdownRendererSettings;
    }

    @Override
    public BodyType getBodyType() {
        return BodyType.NONE;
    }

    @Override
    public OutputType getOutputType() {
        return OutputType.BLOCK;
    }

    @Override
    public String execute(Map<String, String> parameters, String bodyContent, ConversionContext conversionContext) {
        String markdown;
        String sourceName = getParm(parameters, SOURCE_NAME_PARM, SOURCE_NAME_LABEL);
        SourceProperties sourceProperties = markdownRendererSettings.getDeserializedSourcesMap().get(sourceName);

        if (sourceProperties == null) {
            markdown = "Source with name[" + HtmlUtil.htmlEncode(sourceName) + "] no longer available. Contact a Confluence administrator and/or pick another available source.";
        } else {
            try {
                String branch, projectKey, pathMdFile;
                // raw HTML in markdown runs as script in the viewer's session: shown as text unless the administrator allowed it
                // for this source. Nothing in the macro's own parameters can change that, they are the page editor's.
                MarkdownRenderer markdownRenderer = new MarkdownRenderer(!sourceProperties.isAllowRawHtml());
                switch (sourceProperties.getSourceType()) {
                    case GIT:
                        String mainRepository = getParm(parameters, MAIN_REPOSITORY_PARM, MAIN_REPOSITORY_LABEL);
                        projectKey = getParm(parameters, PROJECT_KEY_PARM, PROJECT_KEY_LABEL);
                        pathMdFile = getParm(parameters, PATH_MD_FILE_PARM, PATH_MD_FILE_LABEL).replace('\\', '/');
                        branch = parameters.getOrDefault(BRANCH_PARM, "master");
                        String refFilter = parameters.getOrDefault(REF_FILTER_PARM, "").trim();
                        if (refFilter.isEmpty()) {
                            refFilter = RefSwitcher.DEFAULT_FILTER;
                        }
                        String refSwitcher = "";

                        boolean refSwitcherEnabled = Boolean.parseBoolean(parameters.get(REF_SWITCHER_PARM));

                        if (refSwitcherEnabled && isInteractiveView(conversionContext)) {
                            Map<String, String> refs = Collections.emptyMap();
                            String requestedRef = getRequestedRef();
                            String warning = null;
                            try {
                                refs = new GitMarkdownFetcher(sourceProperties, projectKey, mainRepository, pathMdFile, branch)
                                        .listRefs(Pattern.compile(refFilter));
                                if (requestedRef != null) {
                                    // only refs offered in the drop-down may be opened, whatever the URL says
                                    if (refs.containsKey(requestedRef)) {
                                        branch = requestedRef;
                                    } else {
                                        warning = "Ref [" + requestedRef + "] is not available, showing [" + branch + "] instead.";
                                    }
                                }
                            } catch (PatternSyntaxException pse) {
                                warning = "Invalid ref filter: " + pse.getDescription();
                            } catch (Exception e) {
                                warning = "Could not load branches and tags: " + e.getMessage();
                            }
                            refSwitcher = RefSwitcher.render(refs, branch, warning);
                        }

                        GitMarkdownFetcher gitMarkdownDownloader =
                                new GitMarkdownFetcher(sourceProperties,
                                        projectKey,
                                        mainRepository,
                                        pathMdFile,
                                        branch);
                        // a directory in the file field renders every markdown file directly in it, one after another
                        boolean directory = false;
                        String directoryCheckWarning = "";
                        // a directory view's time limit counts from here: the directory check and the listing are part of it
                        long directoryDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(directoryTimeoutMs);
                        boolean gaveUp = false;
                        try {
                            directory = gitMarkdownDownloader.isDirectory(directoryDeadline);
                        } catch (GitMarkdownFetcher.TimeLimitException e) {
                            // a server this slow would keep the page waiting once more for the file: not asked again
                            gaveUp = true;
                            directoryCheckWarning = "<div class=\"aui-message aui-message-warning\"><p>" + HtmlUtil.htmlEncode(e.getMessage()) + "</p></div>";
                        } catch (Exception e) {
                            // not fatal: the single-file path below reports its own error
                            directoryCheckWarning = "<div class=\"aui-message aui-message-warning\"><p>Could not check whether the path is a directory: "
                                    + HtmlUtil.htmlEncode(String.valueOf(e.getMessage())) + "</p></div>";
                        }
                        String body = "";
                        if (directory) {
                            try {
                                body = renderDirectory(markdownRenderer, sourceProperties, projectKey, mainRepository, pathMdFile, branch, gitMarkdownDownloader,
                                        !Boolean.parseBoolean(parameters.get(HIDE_FILE_HEADERS_PARM)), directoryDeadline);
                            } catch (GitMarkdownFetcher.TimeLimitException e) {
                                // shown like a time limit of the directory check: a warning, and the ref switcher stays to pick another ref
                                body = "<div class=\"aui-message aui-message-warning\"><p>" + HtmlUtil.htmlEncode(e.getMessage()) + "</p></div>";
                            }
                        } else if (!gaveUp) {
                            body = markdownRenderer.fetchAndRender(gitMarkdownDownloader);
                        }
                        markdown = refSwitcher + directoryCheckWarning + body;
                        break;
                    case SUBVERSION:
                        String svnCountry = getParm(parameters, SVN_COUNTRY_PARM, SVN_COUNTRY_LABEL);
                        projectKey = getParm(parameters, PROJECT_KEY_PARM, PROJECT_KEY_LABEL);
                        pathMdFile = getParm(parameters, PATH_MD_FILE_PARM, PATH_MD_FILE_LABEL).replace('\\', '/');

                        branch = parameters.getOrDefault(SVN_BRANCH_PATH_PARM, "branches/int");
                        SubversionMarkdownFetcher subversionMarkdownFetcher = 
                                new SubversionMarkdownFetcher(sourceProperties, 
                                        svnCountry, 
                                        projectKey,
                                        branch,
                                        pathMdFile);
                        markdown = markdownRenderer.fetchAndRender(subversionMarkdownFetcher);
                        break;
                    case PLAIN_URL:
                        String plainUrl = getParm(parameters, PLAIN_URL_PARM, PLAIN_URL_LABEL);

                        PlainUrlMarkdownFetcher plainUrlMarkdownFetcher = new PlainUrlMarkdownFetcher(plainUrl);
                        markdown = markdownRenderer.fetchAndRender(plainUrlMarkdownFetcher);
                        break;
                    default:
                        markdown = "Unsupported Source Type defined[" + sourceProperties.getSourceType() + "] for used Source URL[" + HtmlUtil.htmlEncode(sourceName) + "]";
                }
            } catch (Exception e) {
                markdown = "Exception[" + HtmlUtil.htmlEncode(String.valueOf(e.getMessage())) + "] during " + sourceProperties.getSourceType().getDisplayName() + " source rendering.";
            }
        }

        return markdown;
    }

    // editor only: shows the configured source on the page, no need to open the macro settings
    @Override
    public ImagePlaceholder getImagePlaceholder(Map<String, String> parameters, ConversionContext conversionContext) {
        return new DefaultImagePlaceholder(SourcePlaceholder.url(parameters), null, true);
    }

    private static String renderDirectory(MarkdownRenderer markdownRenderer, SourceProperties sourceProperties, String projectKey,
                                          String mainRepository, String directory, String branch, GitMarkdownFetcher lister,
                                          boolean fileHeaders, long deadline) throws Exception {
        List<String> names = lister.listMarkdownFiles(deadline);
        if (names.isEmpty()) {
            return "<div class=\"aui-message aui-message-warning\"><p>No markdown files in [" + HtmlUtil.htmlEncode(directory)
                    + "] on [" + HtmlUtil.htmlEncode(branch) + "].</p></div>";
        }
        String prefix = directory.replaceAll("^/+|/+$", "");
        Map<String, IMarkdownFetcher> fetchers = new LinkedHashMap<>();
        for (String name : names.subList(0, Math.min(names.size(), DIRECTORY_FILES_LIMIT))) {
            String filePath = prefix.isEmpty() ? name : prefix + "/" + name;
            fetchers.put(filePath, new GitMarkdownFetcher(sourceProperties, projectKey, mainRepository, filePath, branch));
        }
        String warning = names.size() > fetchers.size()
                ? "<div class=\"aui-message aui-message-warning\"><p>Showing the first " + fetchers.size() + " of " + names.size() + " markdown files.</p></div>"
                : "";
        return markdownRenderer.fetchAndRender(fetchers, fileHeaders, deadline) + warning;
    }

    // page view and macro preview only: exports (PDF, Word, ...) have no use for a drop-down
    private static boolean isInteractiveView(ConversionContext conversionContext) {
        String outputType = conversionContext.getOutputType();
        return ConversionContextOutputType.DISPLAY.value().equals(outputType)
                || ConversionContextOutputType.PREVIEW.value().equals(outputType);
    }

    private static String getRequestedRef() {
        HttpServletRequest request = ServletContextThreadLocal.getRequest();
        String ref = request == null ? null : request.getParameter(RefSwitcher.REQUEST_PARM);
        return ref == null || ref.trim().isEmpty() ? null : ref.trim();
    }

    // the macro instance is shared by all requests, so parameters are passed around, never kept in a field
    static String getParm(Map<String, String> parameters, String parmKey, String parmName) {
        return Objects.requireNonNull(parameters.get(parmKey), "Parameter [" + parmName + "] is not defined.");
    }
}
