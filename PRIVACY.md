<a id="top"></a>

# MTS Dialer / Telefon / MTS 拨号器 / MTS 撥號器

**Privacy Policy / Zásady ochrany soukromí / 隐私政策 / 私隱政策**

**[EN / US](#en)** · **[CZ / CS](#cz)** · **[CN (简体)](#cn)** · **[CN / HK (繁體)](#cnhk)**

---

<a id="en"></a>

## PRIVACY POLICY - MTS dialer (cz.mts.phone)

*Last updated: December 8, 2026*

This application serves as the default phone application (dialer) and, optionally, also as the default application for SMS/MMS messages. I respect user privacy and handle sensitive data only to the extent necessary to provide these functions.

### What permissions and data does the application use?

The application requires the following Android system permissions, because they are necessary for its core functions.

**Phone and calls**

- **Contacts (READ_CONTACTS, WRITE_CONTACTS)** – to display contact names, to call them, and to create or edit contacts.
- **Phone / calls (CALL_PHONE, ANSWER_PHONE_CALLS, MANAGE_OWN_CALLS, READ_PHONE_STATE, READ_BASIC_PHONE_STATE)** – to make and answer calls and to determine the call state.
- **Call history (READ_CALL_LOG, WRITE_CALL_LOG)** – to display and manage call history, including deleting entries.
- **Device phone number (READ_PHONE_NUMBERS and related permissions)** – only if required by system functions (e.g. setting the default calling app).
- **Notifications, display over other apps and full-screen notifications (POST_NOTIFICATIONS, SYSTEM_ALERT_WINDOW, USE_FULL_SCREEN_INTENT)** – to display an incoming call.
- **Do Not Disturb (ACCESS_NOTIFICATION_POLICY)** – to respect the Do Not Disturb settings.
- **System permissions for running the application (FOREGROUND_SERVICE, WAKE_LOCK, VIBRATE, MODIFY_AUDIO_SETTINGS, READ_SYNC_SETTINGS)** – for reliable call handling, ringing, vibration and audio management.

**SMS and MMS (only if the user sets the application as the default SMS application)**

- **SMS / MMS (SEND_SMS, READ_SMS, RECEIVE_SMS, RECEIVE_MMS, RECEIVE_WAP_PUSH, WRITE_SMS)** – to send, receive, display and store messages on the device.
- Sending SMS (SEND_SMS) is also used when declining an incoming call with the option to send the caller an automatic SMS message.

The default SMS application function has been optional since version 11.7.X. If the user grants the application the right to become the default SMS application, an additional icon appears on the home screen. Without this consent, the application does not process SMS or MMS (except for the automatic SMS when declining a call, if the user manually confirms sending it).

The application does not collect or store any of this data outside its dedicated storage (allocated by the Android system after installation) on the user's device, and does not transfer it outside the device, except for the case described below.

### Sharing data with third parties

The application does not share data with third parties, with one exception:

If the application callfilter.app or cz.mts.callfilter is installed on the user's device, I pass to it the phone number of an incoming call for which no contact was found. This is used solely for spam detection. Only these numbers are passed, not contacts, call history or message content. If these applications are not installed, nothing is passed.

The applications callfilter.app and cz.mts.callfilter are separate applications with their own privacy policies, which describe how they handle the passed number. I am not responsible for their data processing and recommend that you read their policies.

### How else do I handle data?

The application:

- does not store any data on external servers,
- does not share any other data with third parties,
- does not pass any other information outside the device,
- does not contain analytics tools or advertising,
- works only with data stored on the device and only within the scope of providing calling functions and (if enabled) messaging.

Data the application has access to remains on the user's device and is removed from it upon uninstallation of the application. The exceptions are SMS/MMS messages, contacts and call history, which are data managed by the Android system and which the application only accesses.

### Security

The application itself does not transmit data to any servers, so no leak can occur that way. The security of data stored on the device is handled by the Android system. The number is passed to callfilter.app and cz.mts.callfilter only within the user's device.

### Children

The application is not specifically targeted at children and does not collect or store personal data on its own servers.

### Changes to this policy

If changes to the application's functions occur that would require handling data in a different way, this policy will be updated and the new version will be published on this page, stating the date of the last update.

### Contact

**Ing. Martin Tobola**
martin.tobola@gmail.com

[↑ Choose another language](#top)

---

<a id="cz"></a>

## ZÁSADY OCHRANY SOUKROMÍ - MTS dialer (cz.mts.phone)

*Poslední aktualizace: 08.12.2026*

Tato aplikace slouží jako výchozí telefonní aplikace (dialer) a volitelně také jako výchozí aplikace pro SMS/MMS zprávy. Respektuji soukromí uživatelů a s citlivými údaji zacházím pouze v rozsahu nezbytném pro poskytování těchto funkcí.

### Jaká oprávnění a údaje aplikace využívá?

Aplikace vyžaduje následující oprávnění systému Android, protože jsou nutná pro její základní funkce.

**Telefon a hovory**

- **Kontakty (READ_CONTACTS, WRITE_CONTACTS)** – zobrazení jmen ke kontaktům, možnost jim volat a vytvářet či upravovat kontakty.
- **Telefon / hovory (CALL_PHONE, ANSWER_PHONE_CALLS, MANAGE_OWN_CALLS, READ_PHONE_STATE, READ_BASIC_PHONE_STATE)** – uskutečňování a přijímání hovorů a zjištění stavu hovoru.
- **Historie hovorů (READ_CALL_LOG, WRITE_CALL_LOG)** – zobrazení a správa historie hovorů, včetně mazání záznamů.
- **Telefonní číslo zařízení (READ_PHONE_NUMBERS a související oprávnění)** – pouze pokud to vyžadují systémové funkce (např. nastavení výchozí aplikace pro volání).
- **Oznámení, zobrazení přes jiné aplikace a celoobrazovková oznámení (POST_NOTIFICATIONS, SYSTEM_ALERT_WINDOW, USE_FULL_SCREEN_INTENT)** – zobrazení příchozího hovoru.
- **Režim Nerušit (ACCESS_NOTIFICATION_POLICY)** – respektování nastavení režimu Nerušit.
- **Systémová oprávnění pro běh aplikace (FOREGROUND_SERVICE, WAKE_LOCK, VIBRATE, MODIFY_AUDIO_SETTINGS, READ_SYNC_SETTINGS)** – spolehlivý průběh hovoru, vyzvánění, vibrace a správa zvuku.

**SMS a MMS (pouze pokud uživatel aplikaci nastaví jako výchozí aplikaci pro SMS)**

- **SMS / MMS (SEND_SMS, READ_SMS, RECEIVE_SMS, RECEIVE_MMS, RECEIVE_WAP_PUSH, WRITE_SMS)** – odesílání, příjem, zobrazení a ukládání zpráv v zařízení.
- Odesílání SMS (SEND_SMS) se používá také při odmítnutí příchozího hovoru s možností odeslat volajícímu automatickou SMS zprávu.

Funkce výchozí SMS aplikace je od verze 11.7.X dobrovolná. Pokud uživatel aplikaci přidělí právo stát se výchozí aplikací pro SMS, objeví se na ploše další ikona. Bez tohoto souhlasu aplikace SMS ani MMS nezpracovává (s výjimkou automatické SMS při odmítnutí hovoru, pokud její odeslání uživatel sám ručně potvrdí).

Žádné z těchto údajů aplikace neshromažďuje ani neukládá mimo své vyhrazené úložiště v zařízení uživatele (přidělené systémem Android) a nepřenáší je mimo zařízení, s výjimkou případu popsaného níže.

### Sdílení údajů s třetími stranami

Aplikace nesdílí údaje s třetími stranami, a to s jedinou výjimkou:

Pokud je na zařízení uživatele nainstalována aplikace callfilter.app nebo cz.mts.callfilter, předávám jí telefonní číslo příchozího hovoru, ke kterému nebyl nalezen žádný kontakt. Slouží to výhradně k detekci spamu. Předávají se pouze tato čísla, nikoli kontakty, historie hovorů ani obsah zpráv. Pokud tyto aplikace nainstalovány nejsou, nepředává se nic.

Aplikace callfilter.app a cz.mts.callfilter jsou samostatné aplikace s vlastními zásadami ochrany soukromí, které popisují, jak s předaným číslem nakládají. Za jejich zpracování údajů nenesu odpovědnost a doporučuji se s nimi seznámit.

### Jak s údaji dále nakládám?

Aplikace:

- neukládá žádné údaje na externí servery,
- nesdílí žádné další údaje s třetími stranami,
- nepředává žádné jiné informace mimo zařízení,
- neobsahuje analytické nástroje ani reklamy,
- pracuje pouze s daty uloženými v zařízení a pouze v rámci poskytování funkcí volání a (je-li povoleno) zpráv.

Údaje, ke kterým má aplikace přístup, zůstávají na zařízení uživatele a jsou z něj odstraněny při odinstalaci aplikace. Výjimkou jsou SMS/MMS zprávy, kontakty a historie hovorů, což jsou data, která spravuje systém Android a ke kterým aplikace pouze přistupuje.

### Bezpečnost

Aplikace sama nepřenáší data na žádné servery, a proto nemůže dojít k jejich úniku touto cestou. O bezpečnost dat uložených v zařízení se stará systém Android. Předání čísla aplikacím callfilter.app a cz.mts.callfilter probíhá pouze v rámci zařízení uživatele.

### Děti

Aplikace není cíleně zaměřena na děti a neshromažďuje osobní údaje na vlastních serverech.

### Změny těchto zásad

V případě, že dojde ke změnám funkcí aplikace, které by vyžadovaly práci s daty jiným způsobem, budou tyto zásady aktualizovány a nová verze bude zveřejněna na této stránce s uvedením data poslední aktualizace.

### Kontakt

**Ing. Martin Tobola**
martin.tobola@gmail.com

[↑ Vybrat jiný jazyk](#top)

---

<a id="cn"></a>

## 隐私政策 - MTS 拨号器 (cz.mts.phone)

*最后更新日期:2026年12月8日*

本应用程序作为默认电话应用程序(拨号器)使用,并可选择作为默认短信/彩信应用程序使用。我尊重用户隐私,仅在提供这些功能所必需的范围内处理敏感数据。

### 应用程序使用哪些权限和数据?

本应用程序需要以下 Android 系统权限,因为这些权限是其核心功能所必需的。

**电话和通话**

- **通讯录(READ_CONTACTS、WRITE_CONTACTS)** – 用于显示联系人姓名、拨打电话,以及创建或编辑联系人。
- **电话/通话(CALL_PHONE、ANSWER_PHONE_CALLS、MANAGE_OWN_CALLS、READ_PHONE_STATE、READ_BASIC_PHONE_STATE)** – 用于拨打和接听电话,以及获取通话状态。
- **通话记录(READ_CALL_LOG、WRITE_CALL_LOG)** – 用于显示和管理通话记录,包括删除记录。
- **设备电话号码(READ_PHONE_NUMBERS 及相关权限)** – 仅在系统功能需要时使用(例如设置默认通话应用程序)。
- **通知、在其他应用上层显示和全屏通知(POST_NOTIFICATIONS、SYSTEM_ALERT_WINDOW、USE_FULL_SCREEN_INTENT)** – 用于显示来电。
- **勿扰模式(ACCESS_NOTIFICATION_POLICY)** – 用于遵循勿扰模式设置。
- **应用程序运行所需的系统权限(FOREGROUND_SERVICE、WAKE_LOCK、VIBRATE、MODIFY_AUDIO_SETTINGS、READ_SYNC_SETTINGS)** – 用于确保通话、响铃、振动和音频管理的稳定运行。

**短信和彩信(仅当用户将本应用程序设为默认短信应用程序时)**

- **短信/彩信(SEND_SMS、READ_SMS、RECEIVE_SMS、RECEIVE_MMS、RECEIVE_WAP_PUSH、WRITE_SMS)** – 用于在设备上发送、接收、显示和存储信息。
- 发送短信(SEND_SMS)也用于拒接来电并选择向来电者发送自动短信时。

自 11.7.X 版本起,默认短信应用程序功能为可选功能。如果用户授予本应用程序成为默认短信应用程序的权限,主屏幕上将出现一个额外的图标。未经此同意,本应用程序不会处理短信或彩信(拒接来电时的自动短信除外,前提是用户手动确认发送)。

本应用程序不会在用户设备上其专用存储空间(由 Android 系统在安装后分配)之外收集或存储上述任何数据,也不会将其传输到设备之外,下文所述情况除外。

### 与第三方共享数据

本应用程序不会与第三方共享数据,但有一个例外:

如果用户设备上安装了 callfilter.app 或 cz.mts.callfilter 应用程序,我会将未找到对应联系人的来电的电话号码传递给该应用程序。此举仅用于识别垃圾来电。仅传递这些号码,不会传递联系人、通话记录或信息内容。如果未安装这些应用程序,则不会传递任何内容。

callfilter.app 和 cz.mts.callfilter 是独立的应用程序,拥有各自的隐私政策,其中说明了它们如何处理所传递的号码。我不对它们的数据处理负责,建议您阅读其隐私政策。

### 我如何进一步处理数据?

本应用程序:

- 不会将任何数据存储在外部服务器上,
- 不会与第三方共享任何其他数据,
- 不会将任何其他信息传递到设备之外,
- 不包含分析工具或广告,
- 仅处理存储在设备上的数据,且仅在提供通话功能以及(如已启用)信息功能的范围内使用。

应用程序可访问的数据保留在用户设备上,并在卸载应用程序时从设备中删除。短信/彩信、联系人和通话记录除外,这些是由 Android 系统管理的数据,本应用程序仅对其进行访问。

### 安全性

本应用程序本身不会将数据传输到任何服务器,因此不会通过这种方式发生数据泄露。设备上存储数据的安全性由 Android 系统负责。号码仅在用户设备内部传递给 callfilter.app 和 cz.mts.callfilter。

### 儿童

本应用程序并非专门针对儿童设计,也不会在自有服务器上收集或存储个人数据。

### 政策变更

如果应用程序的功能发生变化,需要以不同方式处理数据,本政策将会更新,新版本将发布在本页面上,并注明最后更新日期。

### 联系方式

**Ing. Martin Tobola**
martin.tobola@gmail.com

[↑ 选择其他语言](#top)

---

<a id="cnhk"></a>

## 私隱政策 - MTS 撥號器 (cz.mts.phone)

*最後更新日期:2026年12月8日*

本應用程式作為預設電話應用程式(撥號器)使用,並可選擇作為預設短訊/彩信應用程式使用。我尊重用戶私隱,僅在提供這些功能所必需的範圍內處理敏感資料。

### 應用程式使用哪些權限和資料?

本應用程式需要以下 Android 系統權限,因為這些權限是其核心功能所必需的。

**電話和通話**

- **聯絡人(READ_CONTACTS、WRITE_CONTACTS)** – 用於顯示聯絡人姓名、致電,以及建立或編輯聯絡人。
- **電話/通話(CALL_PHONE、ANSWER_PHONE_CALLS、MANAGE_OWN_CALLS、READ_PHONE_STATE、READ_BASIC_PHONE_STATE)** – 用於撥打和接聽電話,以及取得通話狀態。
- **通話記錄(READ_CALL_LOG、WRITE_CALL_LOG)** – 用於顯示和管理通話記錄,包括刪除記錄。
- **裝置電話號碼(READ_PHONE_NUMBERS 及相關權限)** – 僅在系統功能需要時使用(例如設定預設通話應用程式)。
- **通知、顯示在其他應用程式上層和全螢幕通知(POST_NOTIFICATIONS、SYSTEM_ALERT_WINDOW、USE_FULL_SCREEN_INTENT)** – 用於顯示來電。
- **請勿打擾模式(ACCESS_NOTIFICATION_POLICY)** – 用於遵循請勿打擾模式設定。
- **應用程式運行所需的系統權限(FOREGROUND_SERVICE、WAKE_LOCK、VIBRATE、MODIFY_AUDIO_SETTINGS、READ_SYNC_SETTINGS)** – 用於確保通話、響鈴、震動和音訊管理的穩定運行。

**短訊和彩信(僅當用戶將本應用程式設為預設短訊應用程式時)**

- **短訊/彩信(SEND_SMS、READ_SMS、RECEIVE_SMS、RECEIVE_MMS、RECEIVE_WAP_PUSH、WRITE_SMS)** – 用於在裝置上傳送、接收、顯示和儲存訊息。
- 傳送短訊(SEND_SMS)亦用於拒接來電並選擇向來電者傳送自動短訊時。

自 11.7.X 版本起,預設短訊應用程式功能為可選功能。如果用戶授予本應用程式成為預設短訊應用程式的權限,主畫面上將出現一個額外的圖示。未經此同意,本應用程式不會處理短訊或彩信(拒接來電時的自動短訊除外,前提是用戶手動確認傳送)。

本應用程式不會在用戶裝置上其專用儲存空間(由 Android 系統在安裝後分配)之外收集或儲存上述任何資料,亦不會將其傳輸到裝置之外,下文所述情況除外。

### 與第三方分享資料

本應用程式不會與第三方分享資料,但有一個例外:

如果用戶裝置上安裝了 callfilter.app 或 cz.mts.callfilter 應用程式,我會將未找到對應聯絡人的來電的電話號碼傳遞給該應用程式。此舉僅用於識別垃圾來電。僅傳遞這些號碼,不會傳遞聯絡人、通話記錄或訊息內容。如果未安裝這些應用程式,則不會傳遞任何內容。

callfilter.app 和 cz.mts.callfilter 是獨立的應用程式,擁有各自的私隱政策,其中說明了它們如何處理所傳遞的號碼。我不對它們的資料處理負責,建議您閱讀其私隱政策。

### 我如何進一步處理資料?

本應用程式:

- 不會將任何資料儲存在外部伺服器上,
- 不會與第三方分享任何其他資料,
- 不會將任何其他資訊傳遞到裝置之外,
- 不包含分析工具或廣告,
- 僅處理儲存在裝置上的資料,且僅在提供通話功能以及(如已啟用)訊息功能的範圍內使用。

應用程式可存取的資料保留在用戶裝置上,並在解除安裝應用程式時從裝置中刪除。短訊/彩信、聯絡人和通話記錄除外,這些是由 Android 系統管理的資料,本應用程式僅對其進行存取。

### 安全性

本應用程式本身不會將資料傳輸到任何伺服器,因此不會透過這種方式發生資料外洩。裝置上儲存資料的安全性由 Android 系統負責。號碼僅在用戶裝置內部傳遞給 callfilter.app 和 cz.mts.callfilter。

### 兒童

本應用程式並非專門針對兒童設計,亦不會在自有伺服器上收集或儲存個人資料。

### 政策變更

如應用程式的功能發生變化,需要以不同方式處理資料,本政策將會更新,新版本將發佈在本頁面上,並註明最後更新日期。

### 聯絡方式

**Ing. Martin Tobola**
martin.tobola@gmail.com

[↑ 選擇其他語言](#top)
