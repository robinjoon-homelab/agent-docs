package xyz.robinjoon.agentdocs.workspace.domain.template

class StaleTemplateVersionException(
    val baseVersion: Int,
    val currentVersion: Int,
) : RuntimeException("the selected template version was $baseVersion but its current version is $currentVersion")
