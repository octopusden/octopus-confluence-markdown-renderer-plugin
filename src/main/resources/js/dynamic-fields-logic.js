(function ($) {
    var MarkdownRendererMacro = function () {};
    var selectedSource;
    var jsSourcesMap = new Map();
    const gitSourceType = "GIT";
    const svnSourceType = "SUBVERSION";
    const plainUrlSourceType = "PLAIN_URL";
    const selectNodes = ["sourceName"];
    const inputNodes = ["svnCountry", "projectKey", "mainRepository", "pathToMarkdownFile", "branch", "plainUrl", "svnBranchPath", "refSwitcher", "refFilter", "hideFileHeaders"];
    const i18nKeyDescNameTempl = "MarkdownRendererPlugin.mdrenderer-macro.param.{0}.{1}.desc";
    const i18nKeyLabelNameTempl = "MarkdownRendererPlugin.mdrenderer-macro.param.{0}.{1}.label";
    var sourceType = "";
    
    var sourceTypeDescs = {
        "MarkdownRendererPlugin.mdrenderer-macro.param.projectKey.git.desc" : "Key of the project",
        "MarkdownRendererPlugin.mdrenderer-macro.param.projectKey.subversion.desc" : "Customer code",
        "MarkdownRendererPlugin.mdrenderer-macro.param.mainRepository.git.desc" : "Repository within project/client folder where markdown file is located",
        "MarkdownRendererPlugin.mdrenderer-macro.param.pathToMarkdownFile.git.desc" : "Path from Main Repository to markdown file, or to a directory to render all its markdown files",
        "MarkdownRendererPlugin.mdrenderer-macro.param.pathToMarkdownFile.subversion.desc" : "Path from Branch folder to markdown file",
        "MarkdownRendererPlugin.mdrenderer-macro.param.branch.git.desc" : "Branch name (Optional, default value: master)"
    };
    
    var sourceTypeLabels = {
        "MarkdownRendererPlugin.mdrenderer-macro.param.projectKey.git.label" : "Project Key",
        "MarkdownRendererPlugin.mdrenderer-macro.param.projectKey.subversion.label" : "Client Code",
        "MarkdownRendererPlugin.mdrenderer-macro.param.pathToMarkdownFile.git.label" : "Path to Markdown File or Directory",
        "MarkdownRendererPlugin.mdrenderer-macro.param.pathToMarkdownFile.subversion.label" : "Path to Markdown File"
    };
    
    MarkdownRendererMacro.prototype.fields = {
        "enum": {
            "sourceName": function (param, options) {
                let paramDiv = AJS.$(Confluence.Templates.MacroBrowser.macroParameterSelect());
                let sourceDropDown = AJS.$("select", paramDiv);
                let prevSourceType = "";
                getSourcesList(sourceDropDown)
                
                sourceDropDown.change(function () {
                    const selectedSource = $("select#macro-param-sourceName option:selected").text();
                    sourceType = jsSourcesMap.get(selectedSource)
                    if (prevSourceType !== sourceType) {
                        prevSourceType = sourceType;
                        showIfNeeded(selectNodes, "select");
                        showIfNeeded(inputNodes, "input");
                        
                        let nodesToHideInput = [];
                        let nodesDescToChange = ["projectKey", "mainRepository", "pathToMarkdownFile", "branch"];
                        let nodesLabelsToChange = ["projectKey", "pathToMarkdownFile"];
                        if (gitSourceType === sourceType) {
                            nodesToHideInput = ["svnCountry", "plainUrl", "svnBranchPath"];
                            setDescriptions(nodesDescToChange, "git");
                            setLabels(nodesLabelsToChange, "git");
                        } else if (svnSourceType === sourceType) {
                            nodesToHideInput = ["plainUrl", "branch", "mainRepository", "refSwitcher", "refFilter", "hideFileHeaders"];
                            setDescriptions(nodesDescToChange, "subversion");
                            setLabels(nodesLabelsToChange, "subversion");
                        } else if (plainUrlSourceType === sourceType) {
                            nodesToHideInput = ["svnCountry", "projectKey", "mainRepository", "pathToMarkdownFile", "branch", "svnBranchPath", "refSwitcher", "refFilter", "hideFileHeaders"];
                        } else { // sourceType is undefined --> hide everything 
                            nodesToHideInput = inputNodes;
                        }
                        hideIfNeeded(nodesToHideInput, "input")
                        initRefSwitcherSection();
                        updateFileHeadersState();
                    }
                });
                
                return new AJS.MacroBrowser.Field(paramDiv, sourceDropDown, options);
            }
        }
    };
    
    $(document).on("change", "input#macro-param-refSwitcher", updateRefSwitcherState);
    $(document).on("input change", "input#macro-param-pathToMarkdownFile", updateFileHeadersState);

    // File names only matter for a directory, so the checkbox is off for a path that looks like a markdown file
    function updateFileHeadersState() {
        const isFile = /\.(md|markdown)\s*$/i.test($("input#macro-param-pathToMarkdownFile").val() || "");
        $("input#macro-param-hideFileHeaders").prop("disabled", isFile);
        $("div#macro-param-div-hideFileHeaders").css("opacity", isFile ? "0.45" : "");
    }

    // Group header sits before the toggle's div: inside it, AUI's absolutely positioned checkbox would land on the header
    function initRefSwitcherSection() {
        if ($("h4.mdrenderer-ref-section").length === 0) {
            $("div#macro-param-div-refSwitcher").before("<h4 class=\"mdrenderer-ref-section\" style=\"margin:16px 0 8px;padding-top:8px;border-top:1px solid var(--ds-border,#dfe1e6)\">Branch / tag switcher</h4>");
            $("div#macro-param-div-refFilter").css("margin-left", "16px");
        }
        // the section's fields are hidden for non-Git sources and while no source is picked, the header goes with them
        $("h4.mdrenderer-ref-section").toggle(gitSourceType === sourceType);
        updateRefSwitcherState();
    }

    // Looks disabled but stays enabled, so the macro browser keeps saving Ref Filter while the switcher is off
    function updateRefSwitcherState() {
        const inactive = !$("input#macro-param-refSwitcher").is(":checked");
        $("div#macro-param-div-refFilter").css({"opacity": inactive ? "0.45" : "", "pointer-events": inactive ? "none" : ""});
    }

    MarkdownRendererMacro.prototype.beforeParamsSet = function (selectedParams, macroSelected) {
        selectedSource = selectedParams.sourceName;
        
        return selectedParams;
    };
    
    function getSourcesList(sourceDropDown) {
        let gitSources = [];
        let svnSources = [];
        let plainUrlSources = [];
        let selectedSourcePresent = false;
        sourceDropDown.empty();
        
        AJS.$.ajax({
            async: true,
            url: AJS.contextPath() + "/rest/mdrenderer_rest/1.0/mdrenderer/sourcesList",
            dataType: 'json',
            timeout: 10000,
            error: function (xhr, textStatus, errorThrown) {
                AJS.logError(errorThrown);
                console.log(`There was an error during dynamic sources list building: ${errorThrown}`);
            },
            success: function (response) {
                gitSources = [];
                svnSources = [];
                plainUrlSources = [];
                
                for (let key in response) {
                    jsSourcesMap.set(key, response[key]);
                    
                    if (gitSourceType === response[key]) {
                        gitSources.push(key);
                    } else if (svnSourceType === response[key]) {
                        svnSources.push(key);
                    } else if (plainUrlSourceType === response[key]) {
                        plainUrlSources.push(key);
                    }
                }
                
                selectedSourcePresent = fillDropdown(sourceDropDown, gitSources, selectedSource, "Git source(s)");
                selectedSourcePresent = fillDropdown(sourceDropDown, svnSources, selectedSource, "Subversion source(s)") || selectedSourcePresent;
                selectedSourcePresent = fillDropdown(sourceDropDown, plainUrlSources, selectedSource, "Plain URL source(s)") || selectedSourcePresent;
                
                if (!selectedSource || !selectedSourcePresent) {
                    sourceDropDown.prepend($("<option selected disabled hidden></option>").val('').html("-- Select Source --")); // Empty val to prevent saving in macro config screen
                    selectedSource = '';
                } 
                $("select#macro-param-sourceName").val(selectedSource).change();
            }
        });
    }
    
    function showIfNeeded(nodesNames, nodeType) {
        for (let node in nodesNames) {
            let fullDivName = `div#macro-param-div-${nodesNames[node]}`;
            let fullParmName = `${nodeType}#macro-param-${nodesNames[node]}`;
            if ($(fullDivName).is(":hidden")) {
                if ($(fullParmName).val() === " ") {
                    $(fullParmName).val("");
                }
                $(fullDivName).show();
            }
        }
    }
    
    function hideIfNeeded(nodesNames, nodeType) {
        for (let node in nodesNames) {
            let fullDivName = `div#macro-param-div-${nodesNames[node]}`;
            let fullParmName = `${nodeType}#macro-param-${nodesNames[node]}`;
            // no :visible check: the sources list may arrive before the dialog is drawn, when nothing counts as visible
            if ($(fullParmName).val().trim() === "") {
                $(fullParmName).val(" ");
            }
            $(fullDivName).hide();
        }
    }
    
    function setDescriptions(nodesNames, sourceType) {
        for (let node in nodesNames) {
            let descText = sourceTypeDescs[(AJS.format(i18nKeyDescNameTempl, nodesNames[node], sourceType.toLowerCase()))];
            $(`div#macro-param-div-${nodesNames[node]}`).find(".macro-param-desc").text(descText);
        }
    }
    
    function setLabels(nodesNames, sourceType) {
        for (let node in nodesNames) {
            let labelText = sourceTypeLabels[(AJS.format(i18nKeyLabelNameTempl, nodesNames[node], sourceType.toLowerCase()))];
            let className = $(`div#macro-param-div-${nodesNames[node]}`).attr("class");
            if (className.endsWith(" required")) {
               labelText += " *";
            }
            $(`div#macro-param-div-${nodesNames[node]}`).find("label").text(labelText);
        }
    }
        
    function fillDropdown(sourceDropDown, sourcesArray, selectedSource, labelText) {
        let selectedSourcePresent = false;
        if (sourcesArray.length !== 0) {
            let appended = sourceDropDown.append(`<optgroup label="${labelText}">`);
            for (let i in sourcesArray) {
                if (selectedSource === sourcesArray[i]) {
                    selectedSourcePresent = true;
                }
                appended.append($("<option></option>").val(sourcesArray[i]).html(sourcesArray[i]));
            }
            sourceDropDown.append("</optgroup>");
        }
        return selectedSourcePresent;
    }
    
    AJS.MacroBrowser.setMacroJsOverride("mdrenderer-macro", new MarkdownRendererMacro());
})(AJS.$);

