/*******************************************************************************
 * Copyright (C) 2020, exense GmbH
 *
 * This file is part of STEP
 *
 * STEP is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * STEP is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with STEP.  If not, see <http://www.gnu.org/licenses/>.
 ******************************************************************************/
package step.automation.packages;

import ch.exense.commons.classloader.ClassLoaderArchiver;
import ch.exense.commons.io.FileHelper;
import org.apache.commons.io.IOUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import step.core.scanner.AnnotationScanner;

import java.io.*;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.List;

import static step.attachments.FileResolver.AP_RESOURCE_PREFIX;

public class JavaAutomationPackageArchive extends AutomationPackageArchive {

    public static String TYPE = "JAVA";

    private static final Logger log = LoggerFactory.getLogger(JavaAutomationPackageArchive.class);

    private final ClassLoader classLoaderForMainApFile;
    private final ClassLoader classLoaderForApAndLibraries;
    private boolean internalClassLoader = false;
    private final ResourcePathMatchingResolver pathMatchingResourceResolver;

    /**
     * Creates a {@link JavaAutomationPackageArchive} from the current application classloader.
     * <p>
     * This constructor is intended exclusively for use by the Step JUnit runner via
     * {@link step.automation.packages.AutomationPackageFromClassLoaderProvider}. It packages the application
     * classloader's content into a temporary archive file. The temporary file is registered for deletion on JVM exit
     * and will not be cleaned up earlier.
     *
     * @throws AutomationPackageReadingException if the temporary archive cannot be created from the classloader
     */
    public JavaAutomationPackageArchive() throws AutomationPackageReadingException {
        this(createFarJarFromClassLoader(), null, null);
    }

    private static File createFarJarFromClassLoader() throws AutomationPackageReadingException {
        //Create a temporary file that will be deleted on exit
        try {
            File tempFile = FileHelper.createTempFile();
            ClassLoaderArchiver.createFatJar(tempFile);
            return tempFile;
        } catch (IOException e) {
            throw new AutomationPackageReadingException("Unable to create the Automation Package Archive from the current application classloader", e);
        }
    }

    public JavaAutomationPackageArchive(File automationPackageFile, File keywordLibFile, String defaultName) throws AutomationPackageReadingException {
        super(automationPackageFile, keywordLibFile, TYPE, defaultName);
        this.internalClassLoader = true;
        if (!isValidForFile(automationPackageFile)) {
            throw new AutomationPackageReadingException("Automation package " + automationPackageFile.getName() + " is neither zip archive nor jar file nor directory");
        }
        try {
            // IMPORTANT!!! The class loader for descriptor file should contain only the main AP file and should not use the parent classloader
            this.classLoaderForMainApFile = new URLClassLoader(new URL[]{automationPackageFile.toURI().toURL()}, null);
            this.pathMatchingResourceResolver = new ResourcePathMatchingResolver(classLoaderForMainApFile);

            // IMPORTANT!!! The class loader used to scan plans and keywords by annotations should contain all the classes from AP file and keyword lib
            // (inclusive the parent classloader)
            this.classLoaderForApAndLibraries = createClassloaderForApWithKeywordLib(automationPackageFile, keywordLibFile);
        } catch (MalformedURLException ex) {
            throw new AutomationPackageReadingException("Unable to read automation package", ex);
        }
    }

    public static boolean isValidForFile(File automationPackageFile) {
        return automationPackageFile.isDirectory() || isArchive(automationPackageFile);
    }

    private static boolean isArchive(File f) {
        int fileSignature = 0;
        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            fileSignature = raf.readInt();
        } catch (IOException e) {
            // handle if you like
        }
        return fileSignature == 0x504B0304 || fileSignature == 0x504B0506 || fileSignature == 0x504B0708;
    }

    private static URLClassLoader createClassloaderForApWithKeywordLib(File automationPackageFile, File keywordLibFile) throws MalformedURLException {
        List<URL> classLoaderUrls = new ArrayList<>();
        classLoaderUrls.add(automationPackageFile.toURI().toURL());
        if (keywordLibFile != null) {
            classLoaderUrls.add(keywordLibFile.toURI().toURL());
        }
        // The parent is the class loader of this application, and is given explicitly: the URLClassLoader constructor
        // without a parent uses the system class loader, which is not the one the application is loaded by in every
        // packaging. Under the Spring Boot launcher of the CLI for instance, the system class loader only sees the
        // outer jar.
        return new URLClassLoader(classLoaderUrls.toArray(new URL[]{}), JavaAutomationPackageArchive.class.getClassLoader());
    }

    @Override
    public boolean hasAutomationPackageDescriptor() {
        for (String metadataFile : METADATA_FILES) {
            URL metadataFileUrl = classLoaderForMainApFile.getResource(metadataFile);
            if (metadataFileUrl != null) {
                return true;
            }
        }
        return false;
    }

    @Override
    public URL getDescriptorYamlUrl() {
        for (String metadataFile : METADATA_FILES) {
            URL yamlDescriptor = classLoaderForMainApFile.getResource(metadataFile);
            if (yamlDescriptor != null) {
                return yamlDescriptor;
            }
        }
        return null;
    }

    @Override
    public InputStream getResourceAsStream(String resourcePath) throws IOException {
        URL url = getResource(resourcePath);
        return openStreamWithoutCaching(url);
    }

    @Override
    public URL getResource(String resourcePath) {
        URL resource = classLoaderForMainApFile.getResource(resourcePath);
        if (log.isDebugEnabled()) {
            log.debug("Obtain resource from automation package: {}", resource);
        }
        return resource;
    }

    @Override
    public List<URL> getResourcesByPattern(String resourcePathPattern) {
        return pathMatchingResourceResolver.getResourcesByPattern(resourcePathPattern);
    }

    public ClassLoader getClassLoaderForMainApFile() {
        return classLoaderForMainApFile;
    }

    public ClassLoader getClassLoaderForApAndLibraries() {
        return classLoaderForApAndLibraries;
    }

    public AnnotationScanner createAnnotationScanner() {
        return AnnotationScanner.forSpecificJarFromURLClassLoader((URLClassLoader) getClassLoaderForApAndLibraries());
    }

    @Override
    public void close() throws IOException {
        if (internalClassLoader && this.classLoaderForMainApFile instanceof Closeable) {
            IOUtils.closeQuietly(((Closeable) this.classLoaderForMainApFile), e -> log.warn("Unable to close the classloader for AP file", e));
        }
        if (internalClassLoader && this.classLoaderForApAndLibraries instanceof Closeable) {
            IOUtils.closeQuietly(((Closeable) this.classLoaderForApAndLibraries), e -> log.warn("Unable to close the classloader for keyword lib", e));
        }
    }

    @Override
    public ResourcePathMatchingResolver getResourcePathMatchingResolver() {
        return new ResourcePathMatchingResolver(this.classLoaderForMainApFile);
    }

    @Override
    public String getArchiveRelativePath(URI resourceUri) {
        if ("jar".equals(resourceUri.getScheme())) {
            String ssp = resourceUri.getSchemeSpecificPart();
            int sep = ssp.indexOf("!/");
            if (sep < 0) {
                throw new IllegalArgumentException("Not a jar entry URI: " + resourceUri);
            }
            return AP_RESOURCE_PREFIX + ssp.substring(sep + 2);
        }

        return AP_RESOURCE_PREFIX + getOriginalFile().toURI().relativize(resourceUri).getPath();
    }
}
