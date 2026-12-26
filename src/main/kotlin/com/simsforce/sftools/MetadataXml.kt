package com.simsforce.sftools

import com.intellij.javaee.ResourceRegistrar
import com.intellij.javaee.StandardResourceProvider

/**
 * Salesforce metadata files name a namespace that has no schema to download, so the IDE reports
 * "URI is not registered". This tells it to accept the namespace.
 */
class SalesforceNamespaceProvider : StandardResourceProvider {
    override fun registerResources(registrar: ResourceRegistrar) {
        registrar.addIgnoredResource("http://soap.sforce.com/2006/04/metadata")
    }
}
