#include <openvr_driver.h>
#include <winsock2.h>
#include <ws2tcpip.h>
#include <atomic>
#include <cstring>
#include <thread>

#pragma comment(lib, "ws2_32.lib")

using namespace vr;

#pragma pack(push, 1)
struct TrackingPacket {
    uint32_t magic; // 0x52565343 ('CSVR')
    float qx, qy, qz, qw;
    uint32_t buttons;
    uint64_t timestamp_ns;
};
#pragma pack(pop)

class CardboardHmdDriver : public ITrackedDeviceServerDriver, public IVRDisplayComponent {
public:
    CardboardHmdDriver(std::atomic<float>* qx, std::atomic<float>* qy, std::atomic<float>* qz, std::atomic<float>* qw)
        : m_qx(qx), m_qy(qy), m_qz(qz), m_qw(qw) {}

    EVRInitError Activate(uint32_t unObjectId) override {
        m_objectId = unObjectId;
        PropertyContainerHandle_t props = VRProperties()->TrackedDeviceToPropertyContainer(m_objectId);
        VRProperties()->SetStringProperty(props, Prop_ModelNumber_String, "CardboardSteamVR_HMD");
        VRProperties()->SetStringProperty(props, Prop_SerialNumber_String, "CSVR-0001");
        VRProperties()->SetFloatProperty(props, Prop_UserIpdMeters_Float, 0.063f);
        VRProperties()->SetFloatProperty(props, Prop_DisplayFrequency_Float, 60.0f);
        VRProperties()->SetFloatProperty(props, Prop_SecondsFromVsyncToPhotons_Float, 0.03f);
        VRProperties()->SetUint64Property(props, Prop_CurrentUniverseId_Uint64, 2);
        return VRInitError_None;
    }

    void Deactivate() override { m_objectId = k_unTrackedDeviceIndexInvalid; }
    void EnterStandby() override {}
    void* GetComponent(const char* pchComponentNameAndVersion) override {
        if (std::strcmp(pchComponentNameAndVersion, IVRDisplayComponent_Version) == 0) {
            return static_cast<IVRDisplayComponent*>(this);
        }
        return nullptr;
    }
    void DebugRequest(const char*, char* pchResponseBuffer, uint32_t unResponseBufferSize) override {
        if (unResponseBufferSize > 0) pchResponseBuffer[0] = 0;
    }

    DriverPose_t GetPose() override {
        DriverPose_t pose = {};
        pose.poseIsValid = true;
        pose.result = TrackingResult_Running_OK;
        pose.deviceIsConnected = true;
        pose.qWorldFromDriverRotation = {1, 0, 0, 0};
        pose.qDriverFromHeadRotation = {1, 0, 0, 0};
        pose.vecPosition[1] = 1.65; // standing eye height (meters)
        pose.qRotation.x = m_qx->load();
        pose.qRotation.y = m_qy->load();
        pose.qRotation.z = m_qz->load();
        pose.qRotation.w = m_qw->load();
        return pose;
    }

    void RunFrame() {
        if (m_objectId != k_unTrackedDeviceIndexInvalid) {
            VRServerDriverHost()->TrackedDevicePoseUpdated(m_objectId, GetPose(), sizeof(DriverPose_t));
        }
    }

    // IVRDisplayComponent
    void GetWindowBounds(int32_t* pnX, int32_t* pnY, uint32_t* pnWidth, uint32_t* pnHeight) override {
        *pnX = 0; *pnY = 0; *pnWidth = 1920; *pnHeight = 1080;
    }
    bool IsDisplayOnDesktop() override { return true; }
    bool IsDisplayRealDisplay() override { return false; }
    void GetRecommendedRenderTargetSize(uint32_t* pnWidth, uint32_t* pnHeight) override {
        *pnWidth = 960; *pnHeight = 1080;
    }
    void GetEyeOutputViewport(EVREye eEye, uint32_t* pnX, uint32_t* pnY, uint32_t* pnWidth, uint32_t* pnHeight) override {
        *pnY = 0; *pnWidth = 960; *pnHeight = 1080;
        *pnX = (eEye == Eye_Left) ? 0 : 960;
    }
    void GetProjectionRaw(EVREye, float* pfLeft, float* pfRight, float* pfTop, float* pfBottom) override {
        *pfLeft = -1.0f; *pfRight = 1.0f; *pfTop = -1.0f; *pfBottom = 1.0f;
    }
    DistortionCoordinates_t ComputeDistortion(EVREye, float fU, float fV) override {
        DistortionCoordinates_t coords;
        coords.rfRed[0] = fU; coords.rfRed[1] = fV;
        coords.rfGreen[0] = fU; coords.rfGreen[1] = fV;
        coords.rfBlue[0] = fU; coords.rfBlue[1] = fV;
        return coords;
    }

private:
    TrackedDeviceIndex_t m_objectId = k_unTrackedDeviceIndexInvalid;
    std::atomic<float>* m_qx;
    std::atomic<float>* m_qy;
    std::atomic<float>* m_qz;
    std::atomic<float>* m_qw;
};

class CardboardServerProvider : public IServerTrackedDeviceProvider {
public:
    EVRInitError Init(IVRDriverContext* pDriverContext) override {
        VR_INIT_SERVER_DRIVER_CONTEXT(pDriverContext);

        m_hmd = new CardboardHmdDriver(&m_qx, &m_qy, &m_qz, &m_qw);
        VRServerDriverHost()->TrackedDeviceAdded("CSVR-0001", TrackedDeviceClass_HMD, m_hmd);

        m_running = true;
        m_udpThread = std::thread(&CardboardServerProvider::UdpLoop, this);
        return VRInitError_None;
    }

    void Cleanup() override {
        m_running = false;
        if (m_sock != INVALID_SOCKET) {
            closesocket(m_sock);
            m_sock = INVALID_SOCKET;
        }
        if (m_udpThread.joinable()) m_udpThread.join();
        delete m_hmd;
        m_hmd = nullptr;
        WSACleanup();
    }

    const char* const* GetInterfaceVersions() override { return k_InterfaceVersions; }
    void RunFrame() override {
        if (m_hmd) m_hmd->RunFrame();
    }
    bool ShouldBlockStandbyMode() override { return false; }
    void EnterStandby() override {}
    void LeaveStandby() override {}

private:
    void UdpLoop() {
        WSADATA wsa;
        if (WSAStartup(MAKEWORD(2, 2), &wsa) != 0) return;
        m_sock = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
        if (m_sock == INVALID_SOCKET) return;

        sockaddr_in addr = {};
        addr.sin_family = AF_INET;
        addr.sin_port = htons(9945);
        addr.sin_addr.s_addr = INADDR_ANY;
        if (bind(m_sock, reinterpret_cast<sockaddr*>(&addr), sizeof(addr)) != 0) return;

        TrackingPacket pkt = {};
        while (m_running) {
            int n = recvfrom(m_sock, reinterpret_cast<char*>(&pkt), sizeof(pkt), 0, nullptr, nullptr);
            if (n == sizeof(TrackingPacket) && pkt.magic == 0x52565343) {
                m_qx.store(pkt.qx);
                m_qy.store(pkt.qy);
                m_qz.store(pkt.qz);
                m_qw.store(pkt.qw);
            }
        }
    }

    CardboardHmdDriver* m_hmd = nullptr;
    std::atomic<bool> m_running{false};
    std::thread m_udpThread;
    SOCKET m_sock = INVALID_SOCKET;
    std::atomic<float> m_qx{0.0f}, m_qy{0.0f}, m_qz{0.0f}, m_qw{1.0f};
};

static CardboardServerProvider g_provider;

extern "C" __declspec(dllexport) void* HmdDriverFactory(const char* pInterfaceName, int* pReturnCode) {
    if (std::strcmp(IServerTrackedDeviceProvider_Version, pInterfaceName) == 0) {
        return &g_provider;
    }
    if (pReturnCode) *pReturnCode = VRInitError_Init_InterfaceNotFound;
    return nullptr;
}
