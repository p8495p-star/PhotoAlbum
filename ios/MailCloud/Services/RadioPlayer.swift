import AVFoundation
import MediaPlayer
import Network
import SwiftUI

struct RadioStation: Identifiable, Hashable {
    let name: String
    let url: URL
    var id: String { url.absoluteString }
}

@MainActor
final class RadioPlayer: ObservableObject {
    static let stations: [RadioStation] = [
        .init(name: "Новогоднее радио", url: URL(string: "https://hls-01-montecarlo.hostingradio.ru/newyear/playlist.m3u8")!),
        .init(name: "Санкт-Петербург (105.9 FM)", url: URL(string: "https://montecarloreg.hostingradio.ru/spb.montecarlo96.aacp")!),
        .init(name: "Москва (102.1 FM)", url: URL(string: "https://hls-01-montecarlo.hostingradio.ru/montecarlo/playlist.m3u8")!),
        .init(name: "Bossa Nova", url: URL(string: "https://hls-01-montecarlo.hostingradio.ru/mcbossa/playlist.m3u8")!),
        .init(name: "Chill Lounge", url: URL(string: "https://hls-01-montecarlo.hostingradio.ru/chilllonge/playlist.m3u8")!),
        .init(name: "Meditation", url: URL(string: "https://hls-01-montecarlo.hostingradio.ru/meditation/playlist.m3u8")!),
        .init(name: "Nights", url: URL(string: "https://hls-01-montecarlo.hostingradio.ru/mcnight/playlist.m3u8")!),
        .init(name: "Sweet", url: URL(string: "https://hls-01-montecarlo.hostingradio.ru/mcsweet/playlist.m3u8")!),
        .init(name: "Wonderful Blues", url: URL(string: "https://hls-01-montecarlo.hostingradio.ru/blues/playlist.m3u8")!),
        .init(name: "Время джаза", url: URL(string: "https://hls-01-montecarlo.hostingradio.ru/mcjazz/playlist.m3u8")!),
        .init(name: "Музыка без слов", url: URL(string: "https://hls-01-montecarlo.hostingradio.ru/muzykabezslov/playlist.m3u8")!),
        .init(name: "Covers", url: URL(string: "https://hls-01-montecarlo.hostingradio.ru/mccovers/playlist.m3u8")!),
        .init(name: "Funk Cocktail", url: URL(string: "https://hls-01-montecarlo.hostingradio.ru/funkcoctail/playlist.m3u8")!),
        .init(name: "Golf Cup", url: URL(string: "https://hls-01-montecarlo.hostingradio.ru/golfcup/playlist.m3u8")!),
        .init(name: "Megapolis", url: URL(string: "https://hls-01-montecarlo.hostingradio.ru/megapolis/playlist.m3u8")!),
        .init(name: "Megapolis by Tenet", url: URL(string: "https://hls-01-montecarlo.hostingradio.ru/megapolis-tenet/playlist.m3u8")!),
        .init(name: "Notestyle", url: URL(string: "https://hls-01-montecarlo.hostingradio.ru/notestyle/playlist.m3u8")!),
        .init(name: "Pioneer × Monte Carlo", url: URL(string: "https://hls-01-montecarlo.hostingradio.ru/stile/playlist.m3u8")!),
        .init(name: "Best of Crossover", url: URL(string: "https://hls-01-montecarlo.hostingradio.ru/crossover/playlist.m3u8")!),
        .init(name: "Золотая коллекция", url: URL(string: "https://hls-01-montecarlo.hostingradio.ru/mcgold/playlist.m3u8")!),
        .init(name: "Мировое кино", url: URL(string: "https://hls-01-montecarlo.hostingradio.ru/mirkino/playlist.m3u8")!),
        .init(name: "Песни о любви", url: URL(string: "https://hls-01-montecarlo.hostingradio.ru/pesniolyubvi/playlist.m3u8")!),
        .init(name: "France", url: URL(string: "https://hls-01-montecarlo.hostingradio.ru/france/playlist.m3u8")!),
        .init(name: "Monte Italiano", url: URL(string: "https://hls-01-montecarlo.hostingradio.ru/italiano/playlist.m3u8")!),
        .init(name: "Summertime", url: URL(string: "https://hls-01-montecarlo.hostingradio.ru/summertime/playlist.m3u8")!),
        .init(name: "Winter Cup", url: URL(string: "https://hls-01-montecarlo.hostingradio.ru/wintercup/playlist.m3u8")!)
    ]

    @Published private(set) var currentIndex = 0
    @Published private(set) var isPlaying = false
    @Published private(set) var isRecovering = false
    @Published private(set) var statusText = "Готово к воспроизведению"

    private var player: AVPlayer?
    private var pathMonitor: NWPathMonitor?
    private let networkQueue = DispatchQueue(label: "ru.mailcloud.ios.radio.network")
    private var playerObservers: [NSObjectProtocol] = []
    private var interruptionObserver: NSObjectProtocol?
    private var retryTask: Task<Void, Never>?
    private var retryAttempt = 0
    private var playbackRequested = false
    private var isNetworkAvailable = true
    private var commandsInstalled = false

    var currentStation: RadioStation { Self.stations[currentIndex] }

    init() {
        configureAudioSession()
        configureNetworkMonitor()
        configureRemoteCommands()
        observeAudioInterruptions()
    }

    func play() {
        retryAttempt = 0
        playbackRequested = true
        if let player {
            player.play()
            isPlaying = true
            isRecovering = false
            statusText = currentStation.name
            updateNowPlaying()
        } else {
            startCurrentStation()
        }
    }

    func pause() {
        playbackRequested = false
        retryTask?.cancel()
        retryTask = nil
        player?.pause()
        isPlaying = false
        isRecovering = false
        statusText = "Пауза"
        updateNowPlaying()
    }

    func stop() {
        playbackRequested = false
        retryTask?.cancel()
        retryTask = nil
        removePlayerObservers()
        player?.pause()
        player = nil
        isPlaying = false
        isRecovering = false
        retryAttempt = 0
        statusText = "Остановлено"
        MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
    }

    func selectStation(_ index: Int, autoplay: Bool = true) {
        guard Self.stations.indices.contains(index) else { return }
        retryTask?.cancel()
        retryTask = nil
        removePlayerObservers()
        player?.pause()
        player = nil
        currentIndex = index
        retryAttempt = 0
        playbackRequested = autoplay
        isPlaying = false
        isRecovering = false
        statusText = currentStation.name
        updateNowPlaying()
        if autoplay { startCurrentStation() }
    }

    func next() {
        selectStation((currentIndex + 1) % Self.stations.count)
    }

    func previous() {
        selectStation((currentIndex - 1 + Self.stations.count) % Self.stations.count)
    }

    private func configureAudioSession() {
        do {
            let audio = AVAudioSession.sharedInstance()
            try audio.setCategory(.playback, mode: .default, options: [])
            try audio.setActive(true)
        } catch {
            AppLog.record("RADIO_AUDIO_SESSION", error: error)
            statusText = error.localizedDescription
        }
    }

    private func configureNetworkMonitor() {
        let monitor = NWPathMonitor()
        pathMonitor = monitor
        monitor.pathUpdateHandler = { [weak self] path in
            Task { @MainActor [weak self] in
                guard let self else { return }
                let wasAvailable = self.isNetworkAvailable
                self.isNetworkAvailable = path.status == .satisfied
                if self.isNetworkAvailable && !wasAvailable && self.playbackRequested {
                    self.scheduleReconnect(immediate: true)
                } else if !self.isNetworkAvailable && self.playbackRequested {
                    self.isPlaying = false
                    self.isRecovering = true
                    self.statusText = "Нет интернета — переподключение…"
                }
            }
        }
        monitor.start(queue: networkQueue)
    }

    private func observeAudioInterruptions() {
        guard interruptionObserver == nil else { return }
        interruptionObserver = NotificationCenter.default.addObserver(
            forName: AVAudioSession.interruptionNotification,
            object: AVAudioSession.sharedInstance(),
            queue: .main
        ) { [weak self] notification in
            Task { @MainActor [weak self] in
                guard let self,
                      let raw = notification.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt,
                      let type = AVAudioSession.InterruptionType(rawValue: raw) else { return }
                if type == .ended && self.playbackRequested {
                    self.configureAudioSession()
                    self.player?.play()
                    self.isPlaying = true
                    self.isRecovering = false
                    self.updateNowPlaying()
                } else if type == .began {
                    self.isPlaying = false
                    self.updateNowPlaying()
                }
            }
        }
    }

    private func configureRemoteCommands() {
        guard !commandsInstalled else { return }
        commandsInstalled = true
        let center = MPRemoteCommandCenter.shared()
        center.playCommand.addTarget { [weak self] _ in
            Task { @MainActor [weak self] in self?.play() }
            return .success
        }
        center.pauseCommand.addTarget { [weak self] _ in
            Task { @MainActor [weak self] in self?.pause() }
            return .success
        }
        center.togglePlayPauseCommand.addTarget { [weak self] _ in
            Task { @MainActor [weak self] in
                guard let self else { return }
                self.isPlaying ? self.pause() : self.play()
            }
            return .success
        }
        center.nextTrackCommand.addTarget { [weak self] _ in
            Task { @MainActor [weak self] in self?.next() }
            return .success
        }
        center.previousTrackCommand.addTarget { [weak self] _ in
            Task { @MainActor [weak self] in self?.previous() }
            return .success
        }
        center.stopCommand.addTarget { [weak self] _ in
            Task { @MainActor [weak self] in self?.stop() }
            return .success
        }
        center.changePlaybackPositionCommand.isEnabled = false
    }

    private func startCurrentStation() {
        guard playbackRequested else { return }
        guard isNetworkAvailable else {
            isRecovering = true
            isPlaying = false
            statusText = "Нет интернета — жду соединение"
            return
        }

        configureAudioSession()
        removePlayerObservers()
        let item = AVPlayerItem(url: currentStation.url)
        let nextPlayer = AVPlayer(playerItem: item)
        nextPlayer.automaticallyWaitsToMinimizeStalling = true
        player = nextPlayer
        addPlayerObservers(for: item)
        nextPlayer.play()

        isPlaying = true
        isRecovering = false
        statusText = currentStation.name
        updateNowPlaying()
    }

    private func addPlayerObservers(for item: AVPlayerItem) {
        let center = NotificationCenter.default
        playerObservers.append(center.addObserver(
            forName: .AVPlayerItemPlaybackStalled, object: item, queue: .main
        ) { [weak self] _ in
            Task { @MainActor [weak self] in self?.scheduleReconnect(immediate: false) }
        })
        playerObservers.append(center.addObserver(
            forName: .AVPlayerItemFailedToPlayToEndTime, object: item, queue: .main
        ) { [weak self] _ in
            Task { @MainActor [weak self] in self?.scheduleReconnect(immediate: false) }
        })
    }

    private func removePlayerObservers() {
        for observer in playerObservers {
            NotificationCenter.default.removeObserver(observer)
        }
        playerObservers.removeAll()
    }

    private func scheduleReconnect(immediate: Bool) {
        guard playbackRequested else { return }
        retryTask?.cancel()
        retryAttempt = min(retryAttempt + 1, 8)
        let delay = immediate ? 0 : min(30, 2 * (1 << max(0, retryAttempt - 1)))
        isRecovering = true
        isPlaying = false
        statusText = "Восстанавливаю радио…"
        retryTask = Task { [weak self] in
            if delay > 0 {
                try? await Task.sleep(nanoseconds: UInt64(delay) * 1_000_000_000)
            }
            guard !Task.isCancelled, let self, self.playbackRequested else { return }
            if self.isNetworkAvailable {
                self.startCurrentStation()
            } else {
                self.statusText = "Нет интернета — жду соединение"
            }
        }
    }

    private func updateNowPlaying() {
        MPNowPlayingInfoCenter.default().nowPlayingInfo = [
            MPMediaItemPropertyTitle: currentStation.name,
            MPMediaItemPropertyAlbumTitle: "Monte Carlo Radio",
            MPNowPlayingInfoPropertyIsLiveStream: true
        ]
        MPNowPlayingInfoCenter.default().playbackState = isPlaying ? .playing : .paused
    }
}
