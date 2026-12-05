
package cz.mts.phone.recorder.scrcpy

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import androidx.annotation.WorkerThread
import cz.mts.phone.BuildConfig
import cz.mts.phone.recorder.RecorderLog
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

private const val TAG = "ServerExtractor"

/**
 * Zajišťuje dostupnost scrcpy-server.jar ve sdíleném úložišti,
 * aby si ho mohl přečíst i spustit privilegovaný shell proces
 * (UID 2000).
 *
 * Zdroje souboru:
 *  - bundled varianta: rozbalení z APK assets
 *  - external varianta: kopie z privátního úložiště aplikace
 *
 * Pracovní kopie může být automaticky odstraněna scrcpy.
 * Originální importovaný soubor zůstává zachován.
 *
 * Adaptováno ze ShizuCallRecorder.
 */
object ServerExtractor {

    private const val IMPORTED_SERVER_DIR = "record_server"

    /**
     * Serializuje všechny operace, které zapisují nebo čtou pracovní kopii
     * a importovaný soubor ([ensureServerFile], [importFromUri]).
     * Bez něj by dvě souběžná volání mohla psát do stejného souboru.
     */
    private val fileLock = Any()

    sealed interface ImportResult {
        data object Success : ImportResult
        data class HashMismatch(val actual: String) : ImportResult
        data class Error(val cause: Throwable) : ImportResult
    }

    /**
     * Vrátí cestu k trvale uloženému importovanému serveru
     * v privátním úložišti aplikace.
     */
    private fun getImportedServerFile(context: Context): File {
        return File(
            File(context.filesDir, IMPORTED_SERVER_DIR),
            "scrcpy-${ScrcpyConfig.SCRCPY_VERSION}-server.jar"
        )
    }

    /** Je server zabalený v APK (varianta bundled)? */
    fun hasBundledAsset(context: Context): Boolean =
        runCatching {
            context.assets.list("")
                ?.contains(BuildConfig.SCRCPY_SERVER_ASSET_NAME) == true
        }.getOrDefault(false)

    /**
     * Rychlá kontrola dostupnosti zdrojového serveru
     * bez ověření SHA-256.
     *
     * Nekontroluje existenci pracovní kopie.
     */
    fun isServerAvailableNoHashControl(context: Context): Boolean {
        return hasBundledAsset(context) ||
            getImportedServerFile(context).isFile
    }

    /**
     * Je server dostupný v assets nebo jako ověřený
     * importovaný soubor v privátním úložišti?
     */
    @WorkerThread
    fun isServerAvailable(context: Context): Boolean {
        if (hasBundledAsset(context)) {
            return true
        }

        val file = getImportedServerFile(context)
        return file.isFile && verifyServerHash(file)
    }

    /**
     * Ujistí se, že pracovní soubor na [serverPath]
     * existuje a má očekávaný SHA-256.
     *
     * Pokud chybí nebo se hash neshoduje:
     *  - bundled: rozbalí server z assets
     *  - external: zkopíruje server z privátního úložiště
     */
    @WorkerThread
    fun ensureServerFile(
        context: Context,
        serverPath: String
    ): Boolean = synchronized(fileLock) {
        val ok = ensureServerFileLocked(context, serverPath)
        if (ok) {
            // Zbylé kopie po pádu / starší verze; aktuální [serverPath] zůstává.
            ScrcpyConfig.pruneStaleServerCopies(context, keepPath = serverPath)
        }
        ok
    }

    private fun ensureServerFileLocked(
        context: Context,
        serverPath: String
    ): Boolean {
        val file = File(serverPath)

        // Existující pracovní kopie je platná.
        if (file.isFile && verifyServerHash(file)) {
            RecorderLog.d(
                TAG,
                "Server file already present and verified: $serverPath"
            )
            return true
        }

        // Bundled varianta.
        if (hasBundledAsset(context)) {
            RecorderLog.d(
                TAG,
                "Server file missing or hash mismatch, extracting from assets..."
            )
            return extractFromAssets(context, file)
        }

        // External varianta.
        val imported = getImportedServerFile(context)

        if (!imported.isFile) {
            RecorderLog.w(
                TAG,
                "Imported server missing - user must import it"
            )
            return false
        }

        if (!verifyServerHash(imported)) {
            RecorderLog.w(
                TAG,
                "Imported server hash mismatch - user must import it again"
            )
            return false
        }

        RecorderLog.d(
            TAG,
            "Restoring server from private storage..."
        )

        return restoreImportedServer(imported, file)
    }

    /**
     * Import souboru vybraného uživatelem (SAF)
     * do privátního úložiště aplikace.
     *
     * Hash se počítá během kopírování do dočasného souboru.
     * Na cílovou cestu se soubor přesune až po ověření.
     *
     * Pracovní kopie se vytvoří až při zahájení nahrávání.
     */
    @WorkerThread
    fun importFromUri(
        context: Context,
        uri: Uri
    ): ImportResult = synchronized(fileLock) {
        importFromUriLocked(context, uri)
    }

    private fun importFromUriLocked(
        context: Context,
        uri: Uri
    ): ImportResult {
        val dest = getImportedServerFile(context)
        val tmp = File(dest.parentFile, dest.name + ".tmp")

        return try {
            dest.parentFile?.mkdirs()

            val digest = MessageDigest.getInstance("SHA-256")

            val input = context.contentResolver.openInputStream(uri)
                ?: return ImportResult.Error(
                    IOException("Can not open file!")
                )

            input.use { ins ->
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(8 * 1024)

                    while (true) {
                        val n = ins.read(buf)
                        if (n == -1) break

                        digest.update(buf, 0, n)
                        out.write(buf, 0, n)
                    }
                }
            }

            val actual = digest.digest()
                .joinToString("") { "%02x".format(it) }

            if (!actual.equals(
                    ScrcpyConfig.EXPECTED_SERVER_SHA256,
                    ignoreCase = true
                )
            ) {
                RecorderLog.w(
                    TAG,
                    "Import hash mismatch: " +
                        "expected=${ScrcpyConfig.EXPECTED_SERVER_SHA256} " +
                        "actual=$actual"
                )

                tmp.delete()
                return ImportResult.HashMismatch(actual)
            }

            moveReplacing(tmp, dest)

            RecorderLog.d(
                TAG,
                "Server imported and verified in private storage: ${dest.path}"
            )

            pruneOldImportedServers(context)

            ImportResult.Success

        } catch (e: Exception) {
            RecorderLog.e(
                TAG,
                "Import failed: ${e.message}",
                e
            )

            tmp.delete()
            ImportResult.Error(e)
        }
    }

    /**
     * Vytvoří pracovní kopii serveru z APK assets.
     */
    private fun extractFromAssets(
        context: Context,
        destFile: File
    ): Boolean {
        return try {
            context.assets
                .open(BuildConfig.SCRCPY_SERVER_ASSET_NAME)
                .use { inputStream ->
                    writeFile(destFile, inputStream)
                }

            val verified = verifyServerHash(destFile)

            if (verified) {
                RecorderLog.d(
                    TAG,
                    "Server extracted and verified: ${destFile.path}"
                )
            } else {
                RecorderLog.w(
                    TAG,
                    "Extraction finished, but hash verification FAILED - deleting file"
                )
                destFile.delete()
            }

            verified

        } catch (e: Exception) {
            RecorderLog.w(
                TAG,
                "Asset extraction failed: ${e.message}"
            )

            destFile.delete()
            false
        }
    }

    /**
     * Vytvoří pracovní kopii serveru z trvale uloženého
     * importovaného souboru.
     *
     * Originální importovaný soubor nijak nemění.
     */
    private fun restoreImportedServer(
        sourceFile: File,
        destFile: File
    ): Boolean {
        return try {
            sourceFile.inputStream().use { inputStream ->
                writeFile(destFile, inputStream)
            }

            val verified = verifyServerHash(destFile)

            if (verified) {
                RecorderLog.d(
                    TAG,
                    "Imported server restored and verified: ${destFile.path}"
                )
            } else {
                RecorderLog.w(
                    TAG,
                    "Server restore finished, but hash verification FAILED - deleting file"
                )

                destFile.delete()
            }

            verified

        } catch (e: Exception) {
            RecorderLog.e(
                TAG,
                "Imported server restore failed: ${e.message}",
                e
            )

            destFile.delete()
            false
        }
    }

    /**
     * Zapíše pracovní kopii serveru a nastaví ji jako
     * world-readable, aby ji přečetl shell proces (UID 2000).
     *
     * Zapisuje se do dočasného souboru vedle cíle a na cílovou cestu
     * se přesune až po dokončení, takže shell nikdy neuvidí
     * napůl zapsaný jar.
     *
     * Nepoužívá se pro zápis do privátního úložiště.
     */
    @SuppressLint("SetWorldReadable")
    private fun writeFile(
        destFile: File,
        input: InputStream
    ) {
        destFile.parentFile?.mkdirs()
        val tmp = File(destFile.parentFile, destFile.name + ".tmp")

        try {
            FileOutputStream(tmp).use { output ->
                input.copyTo(output, 8 * 1024)
            }

            // Čitelný už před přesunem, ať není okno, kdy cíl existuje bez práv.
            tmp.setReadable(true, false)
            moveReplacing(tmp, destFile)
            destFile.setReadable(true, false)
        } finally {
            // Po úspěšném přesunu už neexistuje; při chybě zbyde úklid.
            tmp.delete()
        }
    }

    /**
     * Přesune [src] na [dst] a případný existující cíl nahradí.
     * Preferuje rename (atomický na stejném souborovém systému),
     * jinak spadne na kopii.
     */
    private fun moveReplacing(src: File, dst: File) {
        if (!src.renameTo(dst)) {
            src.copyTo(dst, overwrite = true)
            src.delete()
        }
    }

    /**
     * Smaže z adresáře importovaných serverů vše kromě aktuální verze
     * (jars starších verzí scrcpy i zbylé .tmp soubory). Název souboru
     * obsahuje [ScrcpyConfig.SCRCPY_VERSION], takže se po aktualizaci
     * aplikace starý jar jinak nikdy neodstraní.
     */
    private fun pruneOldImportedServers(context: Context) {
        val current = getImportedServerFile(context)
        current.parentFile?.listFiles()?.forEach { f ->
            if (f.isFile && f.name != current.name) {
                if (f.delete()) {
                    RecorderLog.d(TAG, "Removed stale imported server file: ${f.name}")
                } else {
                    RecorderLog.w(TAG, "Could not remove stale file: ${f.name}")
                }
            }
        }
    }

    /**
     * Ověří SHA-256 souboru proti očekávanému hashi
     * v [ScrcpyConfig.EXPECTED_SERVER_SHA256].
     */
    fun verifyServerHash(file: File): Boolean {
        if (!file.isFile) {
            RecorderLog.e(
                TAG,
                "Cannot verify: file not found at ${file.path}"
            )
            return false
        }

        return try {
            val digest = MessageDigest.getInstance("SHA-256")

            file.inputStream().use { inputStream ->
                val buffer = ByteArray(8192)
                var bytesRead: Int

                while (
                    inputStream.read(buffer)
                        .also { bytesRead = it } != -1
                ) {
                    digest.update(buffer, 0, bytesRead)
                }
            }

            val actualHash = digest.digest()
                .joinToString("") { byte ->
                    "%02x".format(byte)
                }

            val matches = actualHash.equals(
                ScrcpyConfig.EXPECTED_SERVER_SHA256,
                ignoreCase = true
            )

            if (!matches) {
                RecorderLog.w(
                    TAG,
                    "SHA-256 mismatch: " +
                        "expected=${ScrcpyConfig.EXPECTED_SERVER_SHA256} " +
                        "actual=$actualHash"
                )
            }

            matches

        } catch (e: Exception) {
            RecorderLog.e(
                TAG,
                "Hash verification error: ${e.message}",
                e
            )

            false
        }
    }
}
