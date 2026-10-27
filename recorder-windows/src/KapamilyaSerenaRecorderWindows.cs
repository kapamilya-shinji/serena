using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Media;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Speech.Synthesis;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;

namespace KapamilyaSerenaRecorderWindows
{
    internal static class Program
    {
        [STAThread]
        private static void Main()
        {
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            Application.Run(new RecorderMainForm());
        }
    }

    public sealed class RecorderMainForm : Form
    {
        public const string CURRENT_VERSION = "5.3.0";

        [DllImport("winmm.dll", EntryPoint = "mciSendStringW", CharSet = CharSet.Unicode)]
        private static extern int mciSendString(string command, StringBuilder returnValue, int returnLength, IntPtr winHandle);

        private readonly SpeechSynthesizer _tts;
        private readonly string _outputFolder;
        private bool _isRecording;
        private string _tempRawRecordPath;
        private string _lastMasteredWavPreviewPath;
        private string _lastMasteredExportPath;
        private string _lastCoverArtPath;
        private SoundPlayer _previewPlayer;
        private bool _isPlayingPreview;

        private Label _lblStatusBanner;
        private TextBox _txtSongTitle;
        private TextBox _txtArtistName;
        private ComboBox _cmbCodec;
        private CheckBox _chkAutoTrimScreenReader;
        private CheckBox _chkRemoveKeyboardClicks;
        private CheckBox _chkHallReverb;
        private CheckBox _chkCoverTitleOverlay;

        private Button _btnRecordToggle;
        private Button _btnImportAudio;
        private Button _btnGenerateCover;
        private Button _btnPreviewToggle;
        private Button _btnOpenOutputFolder;

        public RecorderMainForm()
        {
            _outputFolder = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory),
                "Shinji_Recordings"
            );
            Directory.CreateDirectory(_outputFolder);

            _tts = new SpeechSynthesizer();
            try
            {
                _tts.SetOutputToDefaultAudioDevice();
            }
            catch { }

            BuildAccessibleUI();
            KeyPreview = true;
            KeyDown += OnFormKeyDown;

            Shown += (s, e) =>
            {
                SpeakAsync(
                    "Kapamilya Serena Recorder for Windows バージョン 5.3.0 へようこそ！" +
                    "F5キーでバックグラウンド48キロヘルツ録音開始と停止、" +
                    "F6キーで既存のFLACやWAVファイルの読み込みと打鍵音・NVDA読み上げノイズ除去マスタリング、" +
                    "F7キーで3000×3000ピクセルJPGジャケットのランダム生成、" +
                    "F8キーでプレビュー再生、F9キーで保存先フォルダを開けるよ！"
                );
            };
        }

        private void SpeakAsync(string message)
        {
            if (InvokeRequired)
            {
                BeginInvoke(new Action(() => SpeakAsync(message)));
                return;
            }
            _lblStatusBanner.Text = message;
            _lblStatusBanner.AccessibleName = message;
            if (!_isRecording)
            {
                try
                {
                    _tts.SpeakAsyncCancelAll();
                    _tts.SpeakAsync(message);
                }
                catch { }
            }
        }

        private void BuildAccessibleUI()
        {
            Text = "Kapamilya Serena Recorder for Windows v" + CURRENT_VERSION + " — アカペラ録音・NVDA/打鍵ノイズ除去・FLACマスタリング＆3000pxジャケット生成";
            Size = new Size(920, 760);
            StartPosition = FormStartPosition.CenterScreen;
            BackColor = Color.FromArgb(10, 14, 28);
            ForeColor = Color.White;
            Font = new Font("Yu Gothic UI", 11.5f, FontStyle.Regular);

            var panel = new FlowLayoutPanel
            {
                Dock = DockStyle.Fill,
                FlowDirection = FlowDirection.TopDown,
                WrapContents = false,
                AutoScroll = true,
                Padding = new Padding(22)
            };

            var lblHeader = new Label
            {
                Text = "Kapamilya Serena Recorder for Windows v" + CURRENT_VERSION + " (Bayanihan • Magna Carta • Kapamilya)",
                Font = new Font("Yu Gothic UI", 15f, FontStyle.Bold),
                ForeColor = Color.FromArgb(255, 222, 115),
                AutoSize = true,
                Margin = new Padding(0, 0, 0, 10)
            };
            panel.Controls.Add(lblHeader);

            _lblStatusBanner = new Label
            {
                Text = "準備完了：F5キーで録音開始、F6キーで既存ファイル読み込み、F7キーで3000×3000pxジャケット生成。保存先: " + _outputFolder,
                AccessibleName = "ステータスバー",
                BackColor = Color.FromArgb(22, 36, 70),
                ForeColor = Color.White,
                Font = new Font("Yu Gothic UI", 11.5f, FontStyle.Bold),
                Size = new Size(850, 68),
                Padding = new Padding(10),
                Margin = new Padding(0, 0, 0, 14)
            };
            panel.Controls.Add(_lblStatusBanner);

            var lblTitle = new Label
            {
                Text = "曲タイトル (&T):",
                AutoSize = true,
                ForeColor = Color.FromArgb(255, 220, 120)
            };
            panel.Controls.Add(lblTitle);

            _txtSongTitle = new TextBox
            {
                Text = "Vocal_Master_Take",
                AccessibleName = "曲タイトル入力欄",
                Size = new Size(850, 34),
                BackColor = Color.FromArgb(20, 28, 48),
                ForeColor = Color.White,
                TabIndex = 0,
                Margin = new Padding(0, 2, 0, 10)
            };
            panel.Controls.Add(_txtSongTitle);

            var lblArtist = new Label
            {
                Text = "アーティスト名 (&A):",
                AutoSize = true,
                ForeColor = Color.FromArgb(255, 220, 120)
            };
            panel.Controls.Add(lblArtist);

            _txtArtistName = new TextBox
            {
                Text = "Shinji Sakiyama",
                AccessibleName = "アーティスト名入力欄",
                Size = new Size(850, 34),
                BackColor = Color.FromArgb(20, 28, 48),
                ForeColor = Color.White,
                TabIndex = 1,
                Margin = new Padding(0, 2, 0, 10)
            };
            panel.Controls.Add(_txtArtistName);

            var lblCodec = new Label
            {
                Text = "書き出しオーディオコーデック (&C):",
                AutoSize = true,
                ForeColor = Color.FromArgb(255, 220, 120)
            };
            panel.Controls.Add(lblCodec);

            _cmbCodec = new ComboBox
            {
                AccessibleName = "書き出しオーディオコーデック選択",
                DropDownStyle = ComboBoxStyle.DropDownList,
                Size = new Size(850, 34),
                BackColor = Color.FromArgb(24, 36, 64),
                ForeColor = Color.White,
                TabIndex = 2,
                Margin = new Padding(0, 2, 0, 12)
            };
            _cmbCodec.Items.AddRange(new object[]
            {
                "FLAC (.flac) — 48kHz 16-bit ロスレス可逆圧縮（配信ストア推奨・同時WAVバックアップ付き）",
                "WAV (.wav) — 48kHz 16-bit 非圧縮リニアPCM"
            });
            _cmbCodec.SelectedIndex = 0;
            panel.Controls.Add(_cmbCodec);

            _chkAutoTrimScreenReader = new CheckBox
            {
                Text = "録音開始・停止時のNVDA/スクリーンリーダー読み上げ声＆キー打鍵音を自動トリミング消去する",
                AccessibleName = "録音前後のNVDA読み上げ声とキー打鍵音を自動トリミング消去する",
                Checked = true,
                AutoSize = true,
                ForeColor = Color.White,
                TabIndex = 3,
                Margin = new Padding(0, 2, 0, 6)
            };
            panel.Controls.Add(_chkAutoTrimScreenReader);

            _chkRemoveKeyboardClicks = new CheckBox
            {
                Text = "歌唱中のキーボード打鍵音・クリック除去＋80Hzローカット＋音圧マスタリング（-1.0 dBFS）を適用",
                AccessibleName = "歌唱中のキーボード打鍵音除去と80Hzローカットと音圧マスタリングを適用",
                Checked = true,
                AutoSize = true,
                ForeColor = Color.White,
                TabIndex = 4,
                Margin = new Padding(0, 2, 0, 6)
            };
            panel.Controls.Add(_chkRemoveKeyboardClicks);

            _chkHallReverb = new CheckBox
            {
                Text = "ナチュラル・アコースティックホールリバーブ（自然な響き）を追加する",
                AccessibleName = "ナチュラル・アコースティックホールリバーブを追加する",
                Checked = false,
                AutoSize = true,
                ForeColor = Color.White,
                TabIndex = 5,
                Margin = new Padding(0, 2, 0, 6)
            };
            panel.Controls.Add(_chkHallReverb);

            _chkCoverTitleOverlay = new CheckBox
            {
                Text = "3000×3000px ジャケット画像に曲名と Shinji Sakiyama の文字を入れる",
                AccessibleName = "3000×3000ピクセルジャケット画像に曲名とアーティスト名を入れる",
                Checked = true,
                AutoSize = true,
                ForeColor = Color.White,
                TabIndex = 6,
                Margin = new Padding(0, 2, 0, 14)
            };
            panel.Controls.Add(_chkCoverTitleOverlay);

            _btnRecordToggle = CreateActionButton(
                "1. アカペラ録音開始 [F5] (NVDA読み上げ終了待ち＋バックグラウンド48kHz録音)",
                Color.FromArgb(185, 28, 52),
                7,
                (s, e) => ToggleRecording()
            );
            panel.Controls.Add(_btnRecordToggle);

            _btnImportAudio = CreateActionButton(
                "2. 既存の音声ファイル (.flac / .wav) を選んでノイズ除去＆FLAC/WAVマスタリング [F6]",
                Color.FromArgb(22, 118, 92),
                8,
                (s, e) => ImportAndMasterAudioFile()
            );
            panel.Controls.Add(_btnImportAudio);

            _btnGenerateCover = CreateActionButton(
                "3. 3000×3000ピクセル 配信ストア用ランダムJPGジャケット生成 (音声解説付き) [F7]",
                Color.FromArgb(145, 88, 16),
                9,
                (s, e) => GenerateRandom3000CoverArt()
            );
            panel.Controls.Add(_btnGenerateCover);

            _btnPreviewToggle = CreateActionButton(
                "4. マスタリング済み音源をプレビュー再生 / 停止 [F8]",
                Color.FromArgb(54, 72, 132),
                10,
                (s, e) => TogglePreviewPlayback()
            );
            panel.Controls.Add(_btnPreviewToggle);

            _btnOpenOutputFolder = CreateActionButton(
                "5. 保存先フォルダ (Desktop\\Shinji_Recordings) をエクスプローラーで開く [F9]",
                Color.FromArgb(88, 44, 138),
                11,
                (s, e) => OpenOutputFolder()
            );
            panel.Controls.Add(_btnOpenOutputFolder);

            Controls.Add(panel);
        }

        private Button CreateActionButton(string label, Color bg, int tabIndex, EventHandler onClick)
        {
            var btn = new Button
            {
                Text = label,
                AccessibleName = label,
                Size = new Size(850, 48),
                BackColor = bg,
                ForeColor = Color.White,
                FlatStyle = FlatStyle.Flat,
                Font = new Font("Yu Gothic UI", 11.5f, FontStyle.Bold),
                TabIndex = tabIndex,
                Margin = new Padding(0, 0, 0, 10)
            };
            btn.Click += onClick;
            return btn;
        }

        private void OnFormKeyDown(object sender, KeyEventArgs e)
        {
            if (e.KeyCode == Keys.F5)
            {
                e.Handled = true;
                ToggleRecording();
            }
            else if (e.KeyCode == Keys.F6)
            {
                e.Handled = true;
                ImportAndMasterAudioFile();
            }
            else if (e.KeyCode == Keys.F7)
            {
                e.Handled = true;
                GenerateRandom3000CoverArt();
            }
            else if (e.KeyCode == Keys.F8)
            {
                e.Handled = true;
                TogglePreviewPlayback();
            }
            else if (e.KeyCode == Keys.F9)
            {
                e.Handled = true;
                OpenOutputFolder();
            }
        }

        private void ToggleRecording()
        {
            if (!_isRecording)
            {
                StopPreview();
                try { _tts.SpeakAsyncCancelAll(); } catch { }

                _isRecording = true;
                _btnRecordToggle.Text = "■ 録音停止 ＆ 自動ノイズ除去・FLAC/WAVマスタリング実行 [F5]";
                _btnRecordToggle.AccessibleName = _btnRecordToggle.Text;
                _btnRecordToggle.BackColor = Color.FromArgb(220, 120, 12);
                _lblStatusBanner.Text = "NVDAのキー読み上げが終わるのを1秒待ってから48kHzマイクを開きます...";

                Task.Run(() =>
                {
                    // Wait 1100ms for NVDA/screen-reader announcement of F5/Enter to finish
                    Thread.Sleep(1100);
                    BeginInvoke(new Action(() =>
                    {
                        string ts = DateTime.Now.ToString("yyyyMMdd_HHmmss");
                        _tempRawRecordPath = Path.Combine(_outputFolder, "Raw_Take_" + ts + ".wav");
                        mciSendString("close kapamilya_rec", null, 0, IntPtr.Zero);
                        mciSendString("open new Type waveaudio Alias kapamilya_rec", null, 0, IntPtr.Zero);
                        mciSendString("set kapamilya_rec time format ms bitspersample 16 channels 1 samplespersec 48000 bytespersec 96000 alignment 2", null, 0, IntPtr.Zero);
                        mciSendString("record kapamilya_rec", null, 0, IntPtr.Zero);
                        _lblStatusBanner.Text = "● 48kHz ロスレス録音中！歌い終わったら F5 キーまたは録音停止ボタンを押してね。";
                    }));
                });
            }
            else
            {
                _isRecording = false;
                _btnRecordToggle.Enabled = false;
                _lblStatusBanner.Text = "録音を停止し、打鍵音・NVDA読み上げノイズ除去とFLAC/WAVマスタリングを実行中...";

                mciSendString("stop kapamilya_rec", null, 0, IntPtr.Zero);
                mciSendString("save kapamilya_rec \"" + _tempRawRecordPath + "\"", null, 0, IntPtr.Zero);
                mciSendString("close kapamilya_rec", null, 0, IntPtr.Zero);

                _btnRecordToggle.Text = "1. アカペラ録音開始 [F5] (NVDA読み上げ終了待ち＋バックグラウンド48kHz録音)";
                _btnRecordToggle.AccessibleName = _btnRecordToggle.Text;
                _btnRecordToggle.BackColor = Color.FromArgb(185, 28, 52);
                _btnRecordToggle.Enabled = true;

                string rawPath = _tempRawRecordPath;
                Task.Run(() => ProcessAndMasterFile(rawPath, "マイク録音テイク"));
            }
        }

        private void ImportAndMasterAudioFile()
        {
            using (var ofd = new OpenFileDialog())
            {
                ofd.Title = "ノイズ除去＆マスタリングする音声ファイル (.flac / .wav) を選択";
                ofd.Filter = "Audio Files (*.flac;*.wav)|*.flac;*.wav|All Files (*.*)|*.*";
                if (ofd.ShowDialog(this) == DialogResult.OK)
                {
                    string selected = ofd.FileName;
                    SpeakAsync("音声ファイルを読み込んでマスタリングを開始するよ。少し待っててね！");
                    Task.Run(() => ProcessAndMasterFile(selected, "読み込みファイル"));
                }
            }
        }

        private void ProcessAndMasterFile(string inputPath, string sourceLabel)
        {
            try
            {
                if (!File.Exists(inputPath))
                {
                    SpeakAsync("録音ファイルが見つからなかったよ。マイク設定を確認してね。");
                    return;
                }

                int sampleRate;
                float[] rawSamples = WindowsAudioCodecEngine.DecodeFlacOrWavToMono(inputPath, out sampleRate);
                if (rawSamples == null || rawSamples.Length == 0)
                {
                    SpeakAsync("音声データが空だったよ。もう一度試してみてね。");
                    return;
                }

                bool trimTts = false;
                bool removeClicks = true;
                bool hallReverb = false;
                string songTitle = "Vocal_Master_Take";
                string artistName = "Shinji Sakiyama";
                int codecIdx = 0;

                Invoke(new Action(() =>
                {
                    trimTts = _chkAutoTrimScreenReader.Checked;
                    removeClicks = _chkRemoveKeyboardClicks.Checked;
                    hallReverb = _chkHallReverb.Checked;
                    songTitle = string.IsNullOrWhiteSpace(_txtSongTitle.Text) ? "Vocal_Master_Take" : _txtSongTitle.Text.Trim();
                    artistName = string.IsNullOrWhiteSpace(_txtArtistName.Text) ? "Shinji Sakiyama" : _txtArtistName.Text.Trim();
                    codecIdx = _cmbCodec.SelectedIndex;
                }));

                double origSec = (double)rawSamples.Length / sampleRate;
                float[] masteredSamples = WindowsVocalMasteringEngine.MasterVocal(
                    rawSamples,
                    sampleRate,
                    trimTts,
                    removeClicks,
                    hallReverb
                );
                double mastSec = (double)masteredSamples.Length / sampleRate;

                string safeStem = MakeSafeFilename(songTitle);
                string ts = DateTime.Now.ToString("yyyyMMdd_HHmmss");
                string wavPath = Path.Combine(_outputFolder, safeStem + "_MASTER_" + ts + ".wav");
                WindowsAudioCodecEngine.WriteWav16Mono(wavPath, masteredSamples, sampleRate);
                _lastMasteredWavPreviewPath = wavPath;

                if (codecIdx == 0)
                {
                    string flacPath = Path.Combine(_outputFolder, safeStem + "_MASTER_" + ts + ".flac");
                    WindowsAudioCodecEngine.WriteFlac16Mono(flacPath, masteredSamples, sampleRate, songTitle, artistName);
                    _lastMasteredExportPath = flacPath;
                }
                else
                {
                    _lastMasteredExportPath = wavPath;
                }

                string formatName = codecIdx == 0 ? "ロスレスFLAC（＋WAV）" : "リニアPCM WAV";
                SpeakAsync(
                    string.Format(
                        "{0}のマスタリングと{1}の書き出しが完了したよ！元の長さ{2:F1}秒から不要ノイズを消去して、{3:F1}秒のクリアなボーカルに仕上げました。保存ファイル名: {4}",
                        sourceLabel,
                        formatName,
                        origSec,
                        mastSec,
                        Path.GetFileName(_lastMasteredExportPath)
                    )
                );
            }
            catch (Exception ex)
            {
                SpeakAsync("マスタリング中にエラーが発生したよ: " + ex.Message);
            }
        }

        private void GenerateRandom3000CoverArt()
        {
            string songTitle = string.IsNullOrWhiteSpace(_txtSongTitle.Text) ? "" : _txtSongTitle.Text.Trim();
            string artistName = string.IsNullOrWhiteSpace(_txtArtistName.Text) ? "Shinji Sakiyama" : _txtArtistName.Text.Trim();
            bool includeText = _chkCoverTitleOverlay.Checked;

            SpeakAsync("3000×3000ピクセルの配信ストア用JPGジャケットをランダム生成してるよ。少し待っててね！");
            Task.Run(() =>
            {
                try
                {
                    string safeStem = MakeSafeFilename(string.IsNullOrEmpty(songTitle) ? "Cover" : songTitle);
                    string ts = DateTime.Now.ToString("yyyyMMdd_HHmmss");
                    string jpgPath = Path.Combine(_outputFolder, safeStem + "_Cover_3000x3000_" + ts + ".jpg");

                    string descJa = WindowsCoverArtGenerator.GenerateRandomCover3000Jpg(
                        jpgPath,
                        songTitle,
                        artistName,
                        includeText
                    );
                    _lastCoverArtPath = jpgPath;
                    SpeakAsync("3000×3000ピクセルJPGジャケットが完成したよ！" + descJa + " 保存ファイル名: " + Path.GetFileName(jpgPath));
                }
                catch (Exception ex)
                {
                    SpeakAsync("ジャケット生成中にエラーが発生したよ: " + ex.Message);
                }
            });
        }

        private void TogglePreviewPlayback()
        {
            if (_isPlayingPreview)
            {
                StopPreview();
                SpeakAsync("プレビュー再生を停止したよ。");
                return;
            }
            if (string.IsNullOrEmpty(_lastMasteredWavPreviewPath) || !File.Exists(_lastMasteredWavPreviewPath))
            {
                SpeakAsync("まだマスタリング済みの音源がないよ。先にF5で録音するか、F6で音声ファイルを読み込んでね！");
                return;
            }
            try
            {
                _tts.SpeakAsyncCancelAll();
                _previewPlayer = new SoundPlayer(_lastMasteredWavPreviewPath);
                _previewPlayer.Play();
                _isPlayingPreview = true;
                _lblStatusBanner.Text = "♪ プレビュー再生中: " + Path.GetFileName(_lastMasteredExportPath ?? _lastMasteredWavPreviewPath);
            }
            catch (Exception ex)
            {
                SpeakAsync("プレビュー再生エラー: " + ex.Message);
            }
        }

        private void StopPreview()
        {
            try
            {
                if (_previewPlayer != null)
                {
                    _previewPlayer.Stop();
                    _previewPlayer.Dispose();
                }
            }
            catch { }
            _previewPlayer = null;
            _isPlayingPreview = false;
        }

        private void OpenOutputFolder()
        {
            try
            {
                Process.Start("explorer.exe", "\"" + _outputFolder + "\"");
                SpeakAsync("保存先フォルダ Shinji_Recordings を開いたよ！");
            }
            catch (Exception ex)
            {
                SpeakAsync("フォルダを開けなかったよ: " + ex.Message);
            }
        }

        private static string MakeSafeFilename(string input)
        {
            var sb = new StringBuilder();
            foreach (char c in input)
            {
                if (Array.IndexOf(Path.GetInvalidFileNameChars(), c) < 0 && c != ' ')
                    sb.Append(c);
                else
                    sb.Append('_');
            }
            return sb.Length > 0 ? sb.ToString() : "Vocal_Take";
        }
    }

    internal static class WindowsAudioCodecEngine
    {
        public static float[] DecodeFlacOrWavToMono(string path, out int sampleRate)
        {
            sampleRate = 48000;
            byte[] all = File.ReadAllBytes(path);
            if (all.Length < 44) return new float[0];

            // Check fLaC magic
            if (all[0] == (byte)'f' && all[1] == (byte)'L' && all[2] == (byte)'a' && all[3] == (byte)'C')
            {
                return DecodeVerbatimOrStandardFlac(all, out sampleRate);
            }

            // Standard RIFF WAVE
            int channels = BitConverter.ToInt16(all, 22);
            if (channels < 1) channels = 1;
            sampleRate = BitConverter.ToInt32(all, 24);
            if (sampleRate < 8000) sampleRate = 48000;
            int bitsPerSample = BitConverter.ToInt16(all, 34);
            if (bitsPerSample != 16) bitsPerSample = 16;

            int dataOffset = 44;
            int pos = 12;
            while (pos + 8 <= all.Length)
            {
                string chunkId = Encoding.ASCII.GetString(all, pos, 4);
                int chunkSize = BitConverter.ToInt32(all, pos + 4);
                if (chunkId == "data")
                {
                    dataOffset = pos + 8;
                    break;
                }
                pos += 8 + Math.Max(0, chunkSize);
            }

            int totalShorts = (all.Length - dataOffset) / 2;
            int frames = totalShorts / channels;
            float[] mono = new float[frames];
            for (int i = 0; i < frames; i++)
            {
                float sum = 0f;
                for (int c = 0; c < channels; c++)
                {
                    int idx = dataOffset + (i * channels + c) * 2;
                    if (idx + 1 < all.Length)
                    {
                        short s = BitConverter.ToInt16(all, idx);
                        sum += s / 32768.0f;
                    }
                }
                mono[i] = sum / channels;
            }
            return mono;
        }

        private static float[] DecodeVerbatimOrStandardFlac(byte[] data, out int sampleRate)
        {
            sampleRate = 48000;
            int pos = 4;
            bool isLastMeta = false;
            long totalSamples = 0;
            while (!isLastMeta && pos + 4 <= data.Length)
            {
                isLastMeta = (data[pos] & 0x80) != 0;
                int metaType = data[pos] & 0x7F;
                int metaLen = (data[pos + 1] << 16) | (data[pos + 2] << 8) | data[pos + 3];
                pos += 4;
                if (metaType == 0 && metaLen >= 34 && pos + 34 <= data.Length)
                {
                    sampleRate = (data[pos + 10] << 12) | (data[pos + 11] << 4) | ((data[pos + 12] >> 4) & 0x0F);
                    totalSamples = (((long)(data[pos + 13] & 0x0F)) << 32)
                                 | ((long)data[pos + 14] << 24)
                                 | ((long)data[pos + 15] << 16)
                                 | ((long)data[pos + 16] << 8)
                                 | data[pos + 17];
                }
                pos += metaLen;
            }

            var samples = new List<float>((int)Math.Min(totalSamples > 0 ? totalSamples : 480000, 50000000));
            while (pos + 6 < data.Length)
            {
                if (data[pos] == 0xFF && (data[pos + 1] & 0xFE) == 0xF8)
                {
                    int p = pos + 4;
                    // Skip UTF-8 frame number
                    byte b0 = data[p++];
                    int extraBytes = 0;
                    if ((b0 & 0x80) == 0) extraBytes = 0;
                    else if ((b0 & 0xE0) == 0xC0) extraBytes = 1;
                    else if ((b0 & 0xF0) == 0xE0) extraBytes = 2;
                    else if ((b0 & 0xF8) == 0xF0) extraBytes = 3;
                    p += extraBytes;
                    if (p + 4 >= data.Length) break;
                    int blockSize = ((data[p] << 8) | data[p + 1]) + 1;
                    p += 2; // blockSize
                    p += 1; // CRC-8
                    if (p < data.Length && data[p] == 0x02) // Verbatim subframe
                    {
                        p++;
                        for (int i = 0; i < blockSize && p + 1 < data.Length; i++)
                        {
                            short s = (short)((data[p] << 8) | data[p + 1]);
                            samples.Add(s / 32768.0f);
                            p += 2;
                        }
                        p += 2; // CRC-16
                        pos = p;
                        continue;
                    }
                }
                pos++;
            }
            return samples.ToArray();
        }

        public static void WriteWav16Mono(string path, float[] samples, int sampleRate)
        {
            using (var fs = new FileStream(path, FileMode.Create, FileAccess.Write))
            using (var bw = new BinaryWriter(fs))
            {
                int dataLen = samples.Length * 2;
                bw.Write(Encoding.ASCII.GetBytes("RIFF"));
                bw.Write(36 + dataLen);
                bw.Write(Encoding.ASCII.GetBytes("WAVEfmt "));
                bw.Write(16);
                bw.Write((short)1);
                bw.Write((short)1);
                bw.Write(sampleRate);
                bw.Write(sampleRate * 2);
                bw.Write((short)2);
                bw.Write((short)16);
                bw.Write(Encoding.ASCII.GetBytes("data"));
                bw.Write(dataLen);

                for (int i = 0; i < samples.Length; i++)
                {
                    float clamped = Math.Max(-1.0f, Math.Min(1.0f, samples[i]));
                    short s = (short)Math.Round(clamped * 32767.0f);
                    bw.Write(s);
                }
            }
        }

        public static void WriteFlac16Mono(string path, float[] samples, int sampleRate, string title, string artist)
        {
            short[] pcm = new short[samples.Length];
            byte[] md5Bytes;
            using (var md5 = MD5.Create())
            {
                byte[] allLe = new byte[samples.Length * 2];
                for (int i = 0; i < samples.Length; i++)
                {
                    float clamped = Math.Max(-1.0f, Math.Min(1.0f, samples[i]));
                    short s = (short)Math.Round(clamped * 32767.0f);
                    pcm[i] = s;
                    allLe[i * 2] = (byte)(s & 0xFF);
                    allLe[i * 2 + 1] = (byte)((s >> 8) & 0xFF);
                }
                md5Bytes = md5.ComputeHash(allLe);
            }

            using (var fs = new FileStream(path, FileMode.Create, FileAccess.Write))
            {
                fs.Write(Encoding.ASCII.GetBytes("fLaC"), 0, 4);

                int blockSize = 4096;
                byte[] streamInfo = new byte[38];
                streamInfo[0] = 0x80; // last metadata block, type 0 (STREAMINFO)
                streamInfo[1] = 0;
                streamInfo[2] = 0;
                streamInfo[3] = 34;
                streamInfo[4] = (byte)((blockSize >> 8) & 0xFF);
                streamInfo[5] = (byte)(blockSize & 0xFF);
                streamInfo[6] = (byte)((blockSize >> 8) & 0xFF);
                streamInfo[7] = (byte)(blockSize & 0xFF);

                long totalSamples = pcm.Length;
                int bpsMinus1 = 15;
                streamInfo[14] = (byte)((sampleRate >> 12) & 0xFF);
                streamInfo[15] = (byte)((sampleRate >> 4) & 0xFF);
                streamInfo[16] = (byte)(((sampleRate & 0x0F) << 4) | ((bpsMinus1 >> 4) & 0x01));
                streamInfo[17] = (byte)(((bpsMinus1 & 0x0F) << 4) | ((int)(totalSamples >> 32) & 0x0F));
                streamInfo[18] = (byte)((totalSamples >> 24) & 0xFF);
                streamInfo[19] = (byte)((totalSamples >> 16) & 0xFF);
                streamInfo[20] = (byte)((totalSamples >> 8) & 0xFF);
                streamInfo[21] = (byte)(totalSamples & 0xFF);
                Buffer.BlockCopy(md5Bytes, 0, streamInfo, 22, 16);
                fs.Write(streamInfo, 0, streamInfo.Length);

                int offset = 0;
                long frameNum = 0;
                while (offset < pcm.Length)
                {
                    int count = Math.Min(blockSize, pcm.Length - offset);
                    byte[] frame = EncodeFlacVerbatimFrame(pcm, offset, count, frameNum, sampleRate);
                    fs.Write(frame, 0, frame.Length);
                    offset += count;
                    frameNum++;
                }
            }
        }

        private static byte[] EncodeFlacVerbatimFrame(short[] pcm, int offset, int count, long frameNum, int sampleRate)
        {
            using (var headerMs = new MemoryStream(32))
            {
                headerMs.WriteByte(0xFF);
                headerMs.WriteByte(0xF8);
                int srCode = sampleRate == 48000 ? 0x0A : (sampleRate == 44100 ? 0x09 : 0x0A);
                headerMs.WriteByte((byte)(0x70 | srCode));
                headerMs.WriteByte(0x08);
                WriteUtf8Long(headerMs, frameNum);
                int bsMinus1 = count - 1;
                headerMs.WriteByte((byte)((bsMinus1 >> 8) & 0xFF));
                headerMs.WriteByte((byte)(bsMinus1 & 0xFF));
                byte[] hdr = headerMs.ToArray();
                byte crc8 = ComputeCrc8(hdr, hdr.Length);

                using (var frameMs = new MemoryStream(hdr.Length + 4 + count * 2))
                {
                    frameMs.Write(hdr, 0, hdr.Length);
                    frameMs.WriteByte(crc8);
                    frameMs.WriteByte(0x02); // Verbatim subframe
                    for (int i = 0; i < count; i++)
                    {
                        short s = pcm[offset + i];
                        frameMs.WriteByte((byte)((s >> 8) & 0xFF));
                        frameMs.WriteByte((byte)(s & 0xFF));
                    }
                    byte[] body = frameMs.ToArray();
                    ushort crc16 = ComputeCrc16(body, body.Length);
                    frameMs.WriteByte((byte)((crc16 >> 8) & 0xFF));
                    frameMs.WriteByte((byte)(crc16 & 0xFF));
                    return frameMs.ToArray();
                }
            }
        }

        private static void WriteUtf8Long(MemoryStream ms, long v)
        {
            if (v < 0x80) ms.WriteByte((byte)v);
            else if (v < 0x800)
            {
                ms.WriteByte((byte)(0xC0 | ((v >> 6) & 0x1F)));
                ms.WriteByte((byte)(0x80 | (v & 0x3F)));
            }
            else if (v < 0x10000)
            {
                ms.WriteByte((byte)(0xE0 | ((v >> 12) & 0x0F)));
                ms.WriteByte((byte)(0x80 | ((v >> 6) & 0x3F)));
                ms.WriteByte((byte)(0x80 | (v & 0x3F)));
            }
            else
            {
                ms.WriteByte((byte)(0xF0 | ((v >> 18) & 0x07)));
                ms.WriteByte((byte)(0x80 | ((v >> 12) & 0x3F)));
                ms.WriteByte((byte)(0x80 | ((v >> 6) & 0x3F)));
                ms.WriteByte((byte)(0x80 | (v & 0x3F)));
            }
        }

        private static byte ComputeCrc8(byte[] data, int len)
        {
            int crc = 0;
            for (int i = 0; i < len; i++)
            {
                crc ^= data[i];
                for (int b = 0; b < 8; b++)
                    crc = (crc & 0x80) != 0 ? ((crc << 1) ^ 0x07) & 0xFF : (crc << 1) & 0xFF;
            }
            return (byte)crc;
        }

        private static ushort ComputeCrc16(byte[] data, int len)
        {
            int crc = 0;
            for (int i = 0; i < len; i++)
            {
                crc ^= (data[i] << 8);
                for (int b = 0; b < 8; b++)
                    crc = (crc & 0x8000) != 0 ? ((crc << 1) ^ 0x8005) & 0xFFFF : (crc << 1) & 0xFFFF;
            }
            return (ushort)crc;
        }
    }

    internal static class WindowsVocalMasteringEngine
    {
        public static float[] MasterVocal(
            float[] raw,
            int sampleRate,
            bool trimStartEnd,
            bool removeClicksAndNoise,
            bool hallReverb)
        {
            int startIdx = 0;
            int endIdx = raw.Length;
            double origSec = (double)raw.Length / sampleRate;

            if (trimStartEnd && origSec > 6.0)
            {
                int winSize = sampleRate;
                int numWins = raw.Length / winSize;
                double[] rms = new double[numWins];
                for (int w = 0; w < numWins; w++)
                {
                    double sum = 0;
                    int baseIdx = w * winSize;
                    for (int i = 0; i < winSize; i++)
                    {
                        double v = raw[baseIdx + i];
                        sum += v * v;
                    }
                    rms[w] = Math.Sqrt(sum / winSize);
                }
                double[] sorted = (double[])rms.Clone();
                Array.Sort(sorted);
                double floor = sorted[Math.Min(numWins - 1, (int)(numWins * 0.15))];
                double thresh = Math.Max(floor * 2.6, 0.0035);

                int first = 2;
                while (first < numWins - 2 && rms[first] < thresh) first++;
                int last = numWins - 3;
                while (last > first && rms[last] < thresh) last--;

                if (first < last)
                {
                    startIdx = Math.Max(sampleRate, first * winSize - sampleRate / 2);
                    endIdx = Math.Min(raw.Length - sampleRate, (last + 1) * winSize + (sampleRate * 3) / 4);
                }
            }

            int len = Math.Max(1, endIdx - startIdx);
            float[] working = new float[len];
            Array.Copy(raw, startIdx, working, 0, len);

            // 80Hz High-Pass Butterworth
            working = ApplyHighPass80Hz(working, sampleRate);

            // Keyboard click suppressor & noise gate
            if (removeClicksAndNoise)
            {
                working = SuppressClicksAndRoomNoise(working, sampleRate);
            }

            // Soft-knee compressor
            working = ApplyCompressor(working, sampleRate);

            if (hallReverb)
            {
                working = ApplyHallReverb(working, sampleRate);
            }

            // Fade in/out & -1.0 dBFS peak normalize
            int fadeIn = Math.Min((int)(sampleRate * 0.25), working.Length / 4);
            int fadeOut = Math.Min((int)(sampleRate * 0.45), working.Length / 4);
            for (int i = 0; i < fadeIn; i++) working[i] *= (float)i / fadeIn;
            for (int i = 0; i < fadeOut; i++) working[working.Length - 1 - i] *= (float)i / fadeOut;

            float maxPeak = 0f;
            for (int i = 0; i < working.Length; i++)
            {
                float a = Math.Abs(working[i]);
                if (a > maxPeak) maxPeak = a;
            }
            if (maxPeak > 1e-5f)
            {
                float gain = 0.88f / maxPeak;
                for (int i = 0; i < working.Length; i++)
                    working[i] = Math.Max(-0.98f, Math.Min(0.98f, working[i] * gain));
            }
            return working;
        }

        private static float[] ApplyHighPass80Hz(float[] input, int sampleRate)
        {
            double w0 = 2.0 * Math.PI * 80.0 / sampleRate;
            double cosW0 = Math.Cos(w0);
            double alpha = Math.Sin(w0) / Math.Sqrt(2.0);
            double a0 = 1.0 + alpha;
            double b0 = ((1.0 + cosW0) / 2.0) / a0;
            double b1 = (-(1.0 + cosW0)) / a0;
            double b2 = ((1.0 + cosW0) / 2.0) / a0;
            double a1 = (-2.0 * cosW0) / a0;
            double a2 = (1.0 - alpha) / a0;

            float[] pass1 = Biquad(input, b0, b1, b2, a1, a2);
            Array.Reverse(pass1);
            float[] pass2 = Biquad(pass1, b0, b1, b2, a1, a2);
            Array.Reverse(pass2);
            return pass2;
        }

        private static float[] Biquad(float[] x, double b0, double b1, double b2, double a1, double a2)
        {
            float[] y = new float[x.Length];
            double x1 = 0, x2 = 0, y1 = 0, y2 = 0;
            for (int i = 0; i < x.Length; i++)
            {
                double x0 = x[i];
                double y0 = b0 * x0 + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
                y[i] = (float)y0;
                x2 = x1; x1 = x0; y2 = y1; y1 = y0;
            }
            return y;
        }

        private static float[] SuppressClicksAndRoomNoise(float[] input, int sampleRate)
        {
            float[] outBuf = (float[])input.Clone();
            int frameLen = Math.Max(1, sampleRate / 100);
            int numFrames = outBuf.Length / frameLen;
            if (numFrames < 10) return outBuf;

            float[] rms = new float[numFrames];
            float[] zcr = new float[numFrames];
            for (int f = 0; f < numFrames; f++)
            {
                int baseIdx = f * frameLen;
                float sumSq = 0f;
                int zc = 0;
                for (int i = 0; i < frameLen; i++)
                {
                    float s = outBuf[baseIdx + i];
                    sumSq += s * s;
                    if (i > 0 && ((s >= 0f && outBuf[baseIdx + i - 1] < 0f) || (s < 0f && outBuf[baseIdx + i - 1] >= 0f)))
                        zc++;
                }
                rms[f] = (float)Math.Sqrt(sumSq / frameLen);
                zcr[f] = (float)zc / frameLen;
            }

            float[] sorted = (float[])rms.Clone();
            Array.Sort(sorted);
            float floor = sorted[Math.Min(numFrames - 1, (int)(numFrames * 0.15))];
            float gateThresh = Math.Max(floor * 1.8f, 0.002f);

            float[] gain = new float[numFrames];
            for (int i = 0; i < numFrames; i++) gain[i] = 1.0f;

            for (int f = 2; f < numFrames - 2; f++)
            {
                float curr = rms[f];
                float[] nb = { rms[f - 2], rms[f - 1], rms[f + 1], rms[f + 2] };
                Array.Sort(nb);
                float sustained = (nb[1] + nb[2]) * 0.5f;

                if (curr > sustained * 2.8f && zcr[f] > 0.12f)
                {
                    gain[f] = Math.Max(0.08f, Math.Min(1.0f, sustained / (curr + 1e-6f)));
                }
                else if (curr < gateThresh)
                {
                    float r = Math.Max(0f, Math.Min(1f, curr / (gateThresh + 1e-6f)));
                    gain[f] = r * r * 0.7f + 0.05f;
                }
            }

            for (int f = 0; f < numFrames; f++)
            {
                float g0 = f == 0 ? gain[0] : gain[f - 1];
                float g1 = gain[f];
                int baseIdx = f * frameLen;
                for (int i = 0; i < frameLen; i++)
                {
                    float a = (float)i / frameLen;
                    outBuf[baseIdx + i] *= (g0 * (1f - a) + g1 * a);
                }
            }
            return outBuf;
        }

        private static float[] ApplyCompressor(float[] input, int sampleRate)
        {
            float[] y = new float[input.Length];
            float env = 0f;
            float att = (float)Math.Exp(-1.0 / (sampleRate * 0.008));
            float rel = (float)Math.Exp(-1.0 / (sampleRate * 0.120));
            const float thresh = 0.22f;
            const float ratio = 2.5f;

            for (int i = 0; i < input.Length; i++)
            {
                float x = input[i];
                float ax = Math.Abs(x);
                env = ax > env ? att * env + (1f - att) * ax : rel * env + (1f - rel) * ax;
                float g = 1.0f;
                if (env > thresh)
                {
                    float comp = thresh + (env - thresh) / ratio;
                    g = comp / (env + 1e-6f);
                }
                y[i] = (float)Math.Tanh(x * g * 1.25);
            }
            return y;
        }

        private static float[] ApplyHallReverb(float[] input, int sampleRate)
        {
            float[] y = (float[])input.Clone();
            int[] delaysMs = { 29, 37, 43, 53 };
            float[] decays = { 0.18f, 0.14f, 0.11f, 0.08f };
            for (int d = 0; d < delaysMs.Length; d++)
            {
                int del = (sampleRate * delaysMs[d]) / 1000;
                float dec = decays[d];
                float[] comb = new float[input.Length];
                for (int i = 0; i < input.Length; i++)
                {
                    float prev = i >= del ? comb[i - del] : 0f;
                    comb[i] = input[i] + prev * 0.45f;
                    y[i] += prev * dec;
                }
            }
            return y;
        }
    }

    internal static class WindowsCoverArtGenerator
    {
        public static string GenerateRandomCover3000Jpg(string outputPath, string songTitle, string artistName, bool includeText)
        {
            byte[] seedBytes = new byte[4];
            using (var rngCrypto = RandomNumberGenerator.Create())
            {
                rngCrypto.GetBytes(seedBytes);
            }
            var rng = new Random(BitConverter.ToInt32(seedBytes, 0));

            string[] themeNames =
            {
                "東洋の真珠と黄金の夜明け",
                "南セブのエメラルドの海と陽光の波紋",
                "桜とサンパギータの交響曲",
                "尊厳の番人（Bantay ng Dangal）の黄金の盾と光の剣",
                "水の都の清流と天上のオーロラ",
                "南十字星とアカペラの星空",
                "永遠の愛の誓い（Asawa ko）と深紅のバラ"
            };
            Color[,] palettes =
            {
                { Color.FromArgb(10, 22, 58), Color.FromArgb(185, 130, 45), Color.FromArgb(255, 220, 115) },
                { Color.FromArgb(6, 48, 66), Color.FromArgb(22, 178, 155), Color.FromArgb(255, 232, 145) },
                { Color.FromArgb(42, 16, 48), Color.FromArgb(188, 92, 128), Color.FromArgb(255, 228, 175) },
                { Color.FromArgb(12, 14, 28), Color.FromArgb(64, 48, 18), Color.FromArgb(255, 208, 65) },
                { Color.FromArgb(8, 18, 42), Color.FromArgb(32, 138, 168), Color.FromArgb(145, 255, 220) },
                { Color.FromArgb(5, 8, 24), Color.FromArgb(38, 28, 74), Color.FromArgb(255, 236, 160) },
                { Color.FromArgb(36, 6, 18), Color.FromArgb(158, 32, 58), Color.FromArgb(255, 215, 110) }
            };

            int idx = rng.Next(themeNames.Length);
            Color cTop = palettes[idx, 0];
            Color cBot = palettes[idx, 1];
            Color cAcc = palettes[idx, 2];

            using (var bmp = new Bitmap(3000, 3000, PixelFormat.Format24bppRgb))
            using (var g = Graphics.FromImage(bmp))
            {
                g.SmoothingMode = SmoothingMode.HighQuality;
                g.TextRenderingHint = System.Drawing.Text.TextRenderingHint.AntiAliasGridFit;

                var rect = new Rectangle(0, 0, 3000, 3000);
                using (var bgBrush = new LinearGradientBrush(rect, cTop, cBot, (float)(rng.NextDouble() * 45.0 + 65.0)))
                {
                    g.FillRectangle(bgBrush, rect);
                }

                float cx = 1350f + rng.Next(300);
                float cy = 1280f + rng.Next(300);
                for (int r = 1; r <= 7; r++)
                {
                    float rad = r * 210f + rng.Next(50);
                    using (var pen = new Pen(Color.FromArgb(40 + rng.Next(65), cAcc), 4f + (8 - r)))
                    {
                        g.DrawEllipse(pen, cx - rad, cy - rad, rad * 2f, rad * 2f);
                    }
                }

                for (int s = 0; s < 160; s++)
                {
                    float sx = rng.Next(3000);
                    float sy = rng.Next(3000);
                    float sr = 4f + rng.Next(22);
                    using (var b = new SolidBrush(Color.FromArgb(55 + rng.Next(160), cAcc)))
                    {
                        g.FillEllipse(b, sx, sy, sr, sr);
                    }
                }

                using (var borderPen = new Pen(Color.FromArgb(160, cAcc), 14f))
                {
                    g.DrawRectangle(borderPen, 90, 90, 2820, 2820);
                }

                if (includeText)
                {
                    var sf = new StringFormat { Alignment = StringAlignment.Center };
                    if (!string.IsNullOrWhiteSpace(songTitle))
                    {
                        using (var titleFont = new Font("Yu Mincho", 92f, FontStyle.Bold, GraphicsUnit.Pixel))
                        using (var whiteBrush = new SolidBrush(Color.White))
                        {
                            g.DrawString(songTitle, titleFont, whiteBrush, new PointF(1500f, 2520f), sf);
                        }
                    }
                    using (var artistFont = new Font("Yu Mincho", 64f, FontStyle.Bold, GraphicsUnit.Pixel))
                    using (var goldBrush = new SolidBrush(cAcc))
                    {
                        g.DrawString(artistName, artistFont, goldBrush, new PointF(1500f, 2680f), sf);
                    }
                }

                ImageCodecInfo jpgEncoder = null;
                foreach (var codec in ImageCodecInfo.GetImageEncoders())
                {
                    if (codec.FormatID == ImageFormat.Jpeg.Guid)
                    {
                        jpgEncoder = codec;
                        break;
                    }
                }
                if (jpgEncoder != null)
                {
                    var encParams = new EncoderParameters(1);
                    encParams.Param[0] = new EncoderParameter(System.Drawing.Imaging.Encoder.Quality, 96L);
                    bmp.Save(outputPath, jpgEncoder, encParams);
                }
                else
                {
                    bmp.Save(outputPath, ImageFormat.Jpeg);
                }
            }

            return "テーマは「" + themeNames[idx] + "」だよ。";
        }
    }
}
