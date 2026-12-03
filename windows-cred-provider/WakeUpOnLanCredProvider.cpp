#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <credentialprovider.h>
#include <ntsecapi.h>
#include <wincred.h>
#include <sddl.h>
#include <strsafe.h>
#include <initguid.h>
#include <new>
#include <string>

#pragma comment(lib, "credui.lib")
#pragma comment(lib, "secur32.lib")
#pragma comment(lib, "advapi32.lib")
#pragma comment(lib, "ole32.lib")

// {8A4E9C21-5F3B-4D7A-9E12-7B6C4D5E8F90}
DEFINE_GUID(CLSID_WakeUpOnLanCredProvider,
    0x8a4e9c21, 0x5f3b, 0x4d7a, 0x9e, 0x12, 0x7b, 0x6c, 0x4d, 0x5e, 0x8f, 0x90);

static LONG g_cRef = 0;

void DllAddRef() { InterlockedIncrement(&g_cRef); }
void DllRelease() { InterlockedDecrement(&g_cRef); }

class CWakeUpOnLanProvider;

class CWakeUpOnLanCredential : public ICredentialProviderCredential
{
public:
    CWakeUpOnLanCredential() : _cRef(1), _hasCreds(false) {}

    IFACEMETHODIMP_(ULONG) AddRef() override { return InterlockedIncrement(&_cRef); }
    IFACEMETHODIMP_(ULONG) Release() override
    {
        LONG c = InterlockedDecrement(&_cRef);
        if (c == 0) delete this;
        return c;
    }
    IFACEMETHODIMP QueryInterface(REFIID riid, void** ppv) override
    {
        if (!ppv) return E_INVALIDARG;
        if (riid == IID_IUnknown || riid == IID_ICredentialProviderCredential)
        {
            *ppv = static_cast<ICredentialProviderCredential*>(this);
            AddRef();
            return S_OK;
        }
        *ppv = nullptr;
        return E_NOINTERFACE;
    }

    IFACEMETHODIMP Advise(ICredentialProviderCredentialEvents*) override { return S_OK; }
    IFACEMETHODIMP UnAdvise() override { return S_OK; }
    IFACEMETHODIMP SetSelected(BOOL* pbAutoLogon) override
    {
        if (pbAutoLogon) *pbAutoLogon = _hasCreds ? TRUE : FALSE;
        return S_OK;
    }
    IFACEMETHODIMP SetDeselected() override { return S_OK; }

    IFACEMETHODIMP GetFieldState(DWORD dwFieldID, CREDENTIAL_PROVIDER_FIELD_STATE* pcpfs, CREDENTIAL_PROVIDER_FIELD_INTERACTIVE_STATE* pcpfis) override
    {
        if (dwFieldID == 0)
        {
            *pcpfs = CPFS_DISPLAY_IN_BOTH;
            *pcpfis = CPFIS_NONE;
            return S_OK;
        }
        return E_INVALIDARG;
    }

    IFACEMETHODIMP GetStringValue(DWORD dwFieldID, PWSTR* ppsz) override
    {
        if (dwFieldID != 0 || !ppsz) return E_INVALIDARG;
        const wchar_t* label = L"WakeUpOnLan-xion Fingerprint";
        size_t bytes = (wcslen(label) + 1) * sizeof(wchar_t);
        *ppsz = static_cast<PWSTR>(CoTaskMemAlloc(bytes));
        if (!*ppsz) return E_OUTOFMEMORY;
        StringCbCopyW(*ppsz, bytes, label);
        return S_OK;
    }

    IFACEMETHODIMP GetBitmapValue(DWORD, HBITMAP*) override { return E_NOTIMPL; }
    IFACEMETHODIMP GetCheckboxValue(DWORD, BOOL*, PWSTR*) override { return E_NOTIMPL; }
    IFACEMETHODIMP GetSubmitButtonValue(DWORD, DWORD*) override { return E_NOTIMPL; }
    IFACEMETHODIMP GetComboBoxValueCount(DWORD, DWORD*, DWORD*) override { return E_NOTIMPL; }
    IFACEMETHODIMP GetComboBoxValueAt(DWORD, DWORD, PWSTR*) override { return E_NOTIMPL; }
    IFACEMETHODIMP SetStringValue(DWORD, PCWSTR) override { return E_NOTIMPL; }
    IFACEMETHODIMP SetCheckboxValue(DWORD, BOOL) override { return S_OK; }
    IFACEMETHODIMP SetComboBoxSelectedValue(DWORD, DWORD) override { return E_NOTIMPL; }
    IFACEMETHODIMP CommandLinkClicked(DWORD) override { return E_NOTIMPL; }

    IFACEMETHODIMP GetSerialization(
        CREDENTIAL_PROVIDER_GET_SERIALIZATION_RESPONSE* pcpgsr,
        CREDENTIAL_PROVIDER_CREDENTIAL_SERIALIZATION* pcpcs,
        PWSTR* ppwszOptionalStatusText,
        CREDENTIAL_PROVIDER_STATUS_ICON* pcpsiOptionalStatusIcon) override
    {
        *pcpgsr = CPGSR_NO_CREDENTIAL_NOT_FINISHED;
        if (ppwszOptionalStatusText) *ppwszOptionalStatusText = nullptr;
        if (pcpsiOptionalStatusIcon) *pcpsiOptionalStatusIcon = CPSI_NONE;

        if (!_hasCreds) return S_OK;

        std::wstring qualifiedUser = _domain.empty() ? _username : (_domain + L"\\" + _username);
        DWORD authPkg = 0;
        HANDLE hLsa = nullptr;
        if (LsaConnectUntrusted(&hLsa) == 0)
        {
            LSA_STRING pkgName;
            pkgName.Buffer = const_cast<PCHAR>("Negotiate");
            pkgName.Length = 9;
            pkgName.MaximumLength = 10;
            LsaLookupAuthenticationPackage(hLsa, &pkgName, &authPkg);
            LsaDeregisterLogonProcess(hLsa);
        }

        DWORD cbSerialization = 0;
        CredPackAuthenticationBufferW(
            0,
            const_cast<PWSTR>(qualifiedUser.c_str()),
            const_cast<PWSTR>(_password.c_str()),
            nullptr,
            &cbSerialization);

        if (cbSerialization == 0) return E_FAIL;

        BYTE* pBuffer = static_cast<BYTE*>(CoTaskMemAlloc(cbSerialization));
        if (!pBuffer) return E_OUTOFMEMORY;

        if (!CredPackAuthenticationBufferW(
                0,
                const_cast<PWSTR>(qualifiedUser.c_str()),
                const_cast<PWSTR>(_password.c_str()),
                pBuffer,
                &cbSerialization))
        {
            CoTaskMemFree(pBuffer);
            return HRESULT_FROM_WIN32(GetLastError());
        }

        ClearCredentials();

        pcpcs->ulAuthenticationPackage = authPkg;
        pcpcs->clsidCredentialProvider = CLSID_WakeUpOnLanCredProvider;
        pcpcs->cbSerialization = cbSerialization;
        pcpcs->rgbSerialization = pBuffer;
        *pcpgsr = CPGSR_RETURN_CREDENTIAL_FINISHED;
        return S_OK;
    }

    IFACEMETHODIMP ReportResult(NTSTATUS, NTSTATUS, PWSTR*, CREDENTIAL_PROVIDER_STATUS_ICON*) override
    {
        ClearCredentials();
        return S_OK;
    }

    void SetCredentials(const std::wstring& domain, const std::wstring& username, const std::wstring& password)
    {
        _domain = domain;
        _username = username;
        _password = password;
        _hasCreds = true;
    }

    void ClearCredentials()
    {
        _hasCreds = false;
        if (!_password.empty())
        {
            SecureZeroMemory(&_password[0], _password.size() * sizeof(wchar_t));
            _password.clear();
        }
        _username.clear();
        _domain.clear();
    }

private:
    ~CWakeUpOnLanCredential() { ClearCredentials(); }

    LONG _cRef;
    bool _hasCreds;
    std::wstring _domain;
    std::wstring _username;
    std::wstring _password;
};

class CWakeUpOnLanProvider : public ICredentialProvider
{
public:
    CWakeUpOnLanProvider()
        : _cRef(1), _cpus(CPUS_INVALID), _pEvents(nullptr), _adviseContext(0),
          _pCred(new (std::nothrow) CWakeUpOnLanCredential()), _hStopEvent(nullptr), _hThread(nullptr)
    {
        DllAddRef();
    }

    IFACEMETHODIMP_(ULONG) AddRef() override { return InterlockedIncrement(&_cRef); }
    IFACEMETHODIMP_(ULONG) Release() override
    {
        LONG c = InterlockedDecrement(&_cRef);
        if (c == 0) delete this;
        return c;
    }
    IFACEMETHODIMP QueryInterface(REFIID riid, void** ppv) override
    {
        if (!ppv) return E_INVALIDARG;
        if (riid == IID_IUnknown || riid == IID_ICredentialProvider)
        {
            *ppv = static_cast<ICredentialProvider*>(this);
            AddRef();
            return S_OK;
        }
        *ppv = nullptr;
        return E_NOINTERFACE;
    }

    IFACEMETHODIMP SetUsageScenario(CREDENTIAL_PROVIDER_USAGE_SCENARIO cpus, DWORD) override
    {
        if (cpus == CPUS_LOGON || cpus == CPUS_UNLOCK_WORKSTATION)
        {
            _cpus = cpus;
            StartPipeThread();
            return S_OK;
        }
        return E_NOTIMPL;
    }

    IFACEMETHODIMP SetSerialization(const CREDENTIAL_PROVIDER_CREDENTIAL_SERIALIZATION*) override { return E_NOTIMPL; }

    IFACEMETHODIMP Advise(ICredentialProviderEvents* pcpe, UINT_PTR upAdviseContext) override
    {
        if (_pEvents) _pEvents->Release();
        _pEvents = pcpe;
        if (_pEvents) _pEvents->AddRef();
        _adviseContext = upAdviseContext;
        return S_OK;
    }

    IFACEMETHODIMP UnAdvise() override
    {
        if (_pEvents)
        {
            _pEvents->Release();
            _pEvents = nullptr;
        }
        _adviseContext = 0;
        return S_OK;
    }

    IFACEMETHODIMP GetFieldDescriptorCount(DWORD* pdwCount) override
    {
        *pdwCount = 1;
        return S_OK;
    }

    IFACEMETHODIMP GetFieldDescriptorAt(DWORD dwIndex, CREDENTIAL_PROVIDER_FIELD_DESCRIPTOR** ppcpfd) override
    {
        if (dwIndex != 0 || !ppcpfd) return E_INVALIDARG;
        auto* pfd = static_cast<CREDENTIAL_PROVIDER_FIELD_DESCRIPTOR*>(
            CoTaskMemAlloc(sizeof(CREDENTIAL_PROVIDER_FIELD_DESCRIPTOR)));
        if (!pfd) return E_OUTOFMEMORY;
        pfd->dwFieldID = 0;
        pfd->cpft = CPFT_LARGE_TEXT;
        pfd->pszLabel = nullptr;
        pfd->guidFieldType = GUID_NULL;
        *ppcpfd = pfd;
        return S_OK;
    }

    IFACEMETHODIMP GetCredentialCount(DWORD* pdwCount, DWORD* pdwDefault, BOOL* pbAutoLogonWithDefault) override
    {
        *pdwCount = _pCred ? 1 : 0;
        *pdwDefault = CREDENTIAL_PROVIDER_NO_DEFAULT;
        *pbAutoLogonWithDefault = FALSE;
        return S_OK;
    }

    IFACEMETHODIMP GetCredentialAt(DWORD dwIndex, ICredentialProviderCredential** ppcpc) override
    {
        if (dwIndex != 0 || !_pCred || !ppcpc) return E_INVALIDARG;
        return _pCred->QueryInterface(IID_ICredentialProviderCredential, reinterpret_cast<void**>(ppcpc));
    }

private:
    ~CWakeUpOnLanProvider()
    {
        StopPipeThread();
        if (_pEvents) _pEvents->Release();
        if (_pCred) _pCred->Release();
        DllRelease();
    }

    void StartPipeThread()
    {
        if (_hThread) return;
        _hStopEvent = CreateEventW(nullptr, TRUE, FALSE, nullptr);
        _hThread = CreateThread(nullptr, 0, PipeThreadProc, this, 0, nullptr);
    }

    void StopPipeThread()
    {
        if (_hStopEvent) SetEvent(_hStopEvent);
        if (_hThread)
        {
            WaitForSingleObject(_hThread, 2000);
            CloseHandle(_hThread);
            _hThread = nullptr;
        }
        if (_hStopEvent)
        {
            CloseHandle(_hStopEvent);
            _hStopEvent = nullptr;
        }
    }

    static DWORD WINAPI PipeThreadProc(LPVOID param)
    {
        auto* self = static_cast<CWakeUpOnLanProvider*>(param);
        PSECURITY_DESCRIPTOR pSD = nullptr;
        ConvertStringSecurityDescriptorToSecurityDescriptorW(
            L"D:(A;;GA;;;SY)(A;;GA;;;BA)(A;;GRGW;;;AU)",
            SDDL_REVISION_1,
            &pSD,
            nullptr);

        SECURITY_ATTRIBUTES sa = { sizeof(SECURITY_ATTRIBUTES), pSD, FALSE };

        while (WaitForSingleObject(self->_hStopEvent, 0) != WAIT_OBJECT_0)
        {
            HANDLE hPipe = CreateNamedPipeW(
                L"\\\\.\\pipe\\WakeUpOnLanUnlock",
                PIPE_ACCESS_INBOUND | FILE_FLAG_OVERLAPPED,
                PIPE_TYPE_BYTE | PIPE_READMODE_BYTE | PIPE_WAIT,
                1, 0, 2048, 0, pSD ? &sa : nullptr);

            if (hPipe == INVALID_HANDLE_VALUE)
            {
                Sleep(500);
                continue;
            }

            OVERLAPPED ov = {};
            ov.hEvent = CreateEventW(nullptr, TRUE, FALSE, nullptr);
            BOOL connected = ConnectNamedPipe(hPipe, &ov);
            if (!connected && GetLastError() == ERROR_IO_PENDING)
            {
                HANDLE handles[2] = { self->_hStopEvent, ov.hEvent };
                DWORD wait = WaitForMultipleObjects(2, handles, FALSE, INFINITE);
                if (wait == WAIT_OBJECT_0)
                {
                    CancelIo(hPipe);
                    CloseHandle(ov.hEvent);
                    CloseHandle(hPipe);
                    break;
                }
                connected = TRUE;
            }
            CloseHandle(ov.hEvent);

            if (connected || GetLastError() == ERROR_PIPE_CONNECTED)
            {
                wchar_t buf[1024] = {};
                DWORD bytesRead = 0;
                if (ReadFile(hPipe, buf, sizeof(buf) - sizeof(wchar_t), &bytesRead, nullptr) && bytesRead > 0)
                {
                    std::wstring msg(buf);
                    size_t p1 = msg.find(L'\n');
                    size_t p2 = (p1 != std::wstring::npos) ? msg.find(L'\n', p1 + 1) : std::wstring::npos;
                    if (p1 != std::wstring::npos && p2 != std::wstring::npos && self->_pCred)
                    {
                        std::wstring domain = msg.substr(0, p1);
                        std::wstring user = msg.substr(p1 + 1, p2 - p1 - 1);
                        std::wstring pass = msg.substr(p2 + 1);
                        self->_pCred->SetCredentials(domain, user, pass);
                        SecureZeroMemory(&pass[0], pass.size() * sizeof(wchar_t));
                        if (self->_pEvents)
                        {
                            self->_pEvents->CredentialsChanged(self->_adviseContext);
                        }
                    }
                    SecureZeroMemory(buf, sizeof(buf));
                }
            }
            CloseHandle(hPipe);
        }

        if (pSD) LocalFree(pSD);
        return 0;
    }

    LONG _cRef;
    CREDENTIAL_PROVIDER_USAGE_SCENARIO _cpus;
    ICredentialProviderEvents* _pEvents;
    UINT_PTR _adviseContext;
    CWakeUpOnLanCredential* _pCred;
    HANDLE _hStopEvent;
    HANDLE _hThread;
};

class CClassFactory : public IClassFactory
{
public:
    CClassFactory() : _cRef(1) { DllAddRef(); }
    IFACEMETHODIMP_(ULONG) AddRef() override { return InterlockedIncrement(&_cRef); }
    IFACEMETHODIMP_(ULONG) Release() override
    {
        LONG c = InterlockedDecrement(&_cRef);
        if (c == 0) delete this;
        return c;
    }
    IFACEMETHODIMP QueryInterface(REFIID riid, void** ppv) override
    {
        if (!ppv) return E_INVALIDARG;
        if (riid == IID_IUnknown || riid == IID_IClassFactory)
        {
            *ppv = static_cast<IClassFactory*>(this);
            AddRef();
            return S_OK;
        }
        *ppv = nullptr;
        return E_NOINTERFACE;
    }
    IFACEMETHODIMP CreateInstance(IUnknown* pUnkOuter, REFIID riid, void** ppv) override
    {
        if (pUnkOuter) return CLASS_E_NOAGGREGATION;
        auto* p = new (std::nothrow) CWakeUpOnLanProvider();
        if (!p) return E_OUTOFMEMORY;
        HRESULT hr = p->QueryInterface(riid, ppv);
        p->Release();
        return hr;
    }
    IFACEMETHODIMP LockServer(BOOL fLock) override
    {
        if (fLock) DllAddRef();
        else DllRelease();
        return S_OK;
    }
private:
    ~CClassFactory() { DllRelease(); }
    LONG _cRef;
};

STDAPI DllCanUnloadNow() { return (g_cRef > 0) ? S_FALSE : S_OK; }

STDAPI DllGetClassObject(REFCLSID rclsid, REFIID riid, void** ppv)
{
    if (rclsid != CLSID_WakeUpOnLanCredProvider) return CLASS_E_CLASSNOTAVAILABLE;
    auto* p = new (std::nothrow) CClassFactory();
    if (!p) return E_OUTOFMEMORY;
    HRESULT hr = p->QueryInterface(riid, ppv);
    p->Release();
    return hr;
}

BOOL APIENTRY DllMain(HMODULE, DWORD, LPVOID) { return TRUE; }
