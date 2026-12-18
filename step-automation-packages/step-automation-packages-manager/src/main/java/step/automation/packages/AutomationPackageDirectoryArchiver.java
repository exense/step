/*******************************************************************************
 * Copyright (C) 2026, exense GmbH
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

import ch.exense.commons.io.FileHelper;
import step.automation.packages.apignore.ApIgnoreFileFilter;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Objects;
import java.util.function.Function;

/**
 * Packs an automation package directory into an archive ({@code .stz}), leaving out the files listed in its
 * {@code .apignore}.
 */
public class AutomationPackageDirectoryArchiver {

    public static final String ARCHIVE_EXTENSION = ".stz";

    private AutomationPackageDirectoryArchiver() {
    }

    /**
     * @param directory the automation package directory
     * @return a new archive named after the directory, in a new temporary directory. The caller deletes both
     * @throws IOException if the directory cannot be read or the archive cannot be written
     */
    public static File pack(File directory) throws IOException {
        Objects.requireNonNull(directory, "directory must not be null");
        if (!directory.isDirectory()) {
            throw new IllegalArgumentException(directory.getAbsolutePath() + " is not a directory");
        }
        Function<File, Boolean> fileFilter = null;
        ApIgnoreFileFilter apIgnore = ApIgnoreFileFilter.of(directory.toPath());
        if (apIgnore != null) {
            fileFilter = candidate -> apIgnore.accept(candidate.toPath());
        }
        File tempDirectory = Files.createTempDirectory("ap-archive").toFile();
        File archive = new File(tempDirectory, directory.getName() + ARCHIVE_EXTENSION);
        try {
            FileHelper.zip(directory, archive, fileFilter);
        } catch (IOException | RuntimeException e) {
            FileHelper.deleteFolder(tempDirectory);
            throw e;
        }
        return archive;
    }
}
