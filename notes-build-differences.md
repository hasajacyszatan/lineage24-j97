# Tablet live filesystem vs local build images (2026-12-18)

> **Update 2026-12-18 16:45:** this file describes the *old* pre-repartition
> tablet vs the 2026-12-16 baseline images (`out/system.img` / `out/vendor.img`).
> The tablet was then repartitioned and reinstalled; all old live differences
> are now baked into `out/install-20261218/system-installed.img` (sha256
> `ba08e4f6…`) and `out/install-20261218/vendor-installed.img` (sha256
> `4ca4a786…`), which are what is flashed on p1/p2. See §4 and `notes.md` §13
> for the current partition/swap/zram/module/build state.

Comparison of the running iPad mini 4 (`j97`, adb serial `<ADB_SERIAL>`) against the last locally built images `out/vendor.img` and `out/system.img` (built 2026-12-16, `ro.vendor.build.date=Wed Dec 16 19:12:17 UTC 2026`). Mounted read-only at `/tmp/opencode/vendor-build-mnt` and `/tmp/opencode/system-build-mnt`; hashes computed over every file on both sides.
## 1. `/vendor` summary
- Image: 1192 files; live: 1217 files.
- 108 common files differ in content; 25 files exist only live; 0 files exist only in the image.
- All 103 differing kernel modules are dated 2026-12-17 13:44:47 on the tablet (rebuilt set), except `apple-vxd.ko` and `videobuf2-dma-sg.ko`, swapped live 2026-12-18 15:44:33.

### 1.1 Differing common non-module files
| path | build md5 | live md5 |
|---|---|---|
| `build.prop` | `dc0dd13d6b00194dfb7cbf594715e26f` | `7e99f4f9afdc276ee8f3db578d77d403` |
| `lib64/android.hardware.common-V2-ndk.so` | `010719d8d5a5199558fcb4ca0d7e138c` | `d1f7e0a3e66b652111a8442a808bb2cc` |
| `lib64/android.hardware.graphics.common-V7-ndk.so` | `c469fa66c8b45c76f4d5ec23023bb9eb` | `89438a1292452d23deffe3868a150d05` |
| `lib64/hw/vulkan.imagination.so` | `f1f352fd7bc978bc277594d3a1a62bd1` | `b3330dba2a2cdaea08b8d0fa7ada8d15` |
| `lib64/libminigbm_gralloc_upstream.so` | `4fc5b080613e6e3ee4761f31534dbde3` | `049b4d18b44cf695aaf3776357bf5125` |

#### `build.prop` live vs build image
```diff
--- /dev/fd/63	2026-12-18 16:04:46.836562189 +0100
+++ /dev/fd/62	2026-12-18 16:04:46.836562189 +0100
@@ -113,12 +113,8 @@
 ro.opengles.version=196610
 vendor.usb.configfs=1
 media.c2.hal.selection=aidl
-dalvik.vm.heapstartsize=8m
 dalvik.vm.heapgrowthlimit=192m
 dalvik.vm.heapsize=512m
-dalvik.vm.heaptargetutilization=0.75
-dalvik.vm.heapminfree=512k
-dalvik.vm.heapmaxfree=8m
 ####################################
 # from variable PRODUCT_DEFAULT_PROPERTY_OVERRIDES
 ####################################
@@ -127,14 +123,17 @@
 ####################################
 debug.renderengine.backend=skiavkthreaded
 ro.surface_flinger.supports_background_blur=false
-ro.surface_flinger.use_content_detection_for_refresh_rate=true
 ro.surface_flinger.max_frame_buffer_acquired_buffers=3
-debug.sf.latch_unsignaled=1
-ro.surface_flinger.vsync_event_phase_offset_ns=2000000
-ro.surface_flinger.vsync_sf_event_phase_offset_ns=6000000
 ro.hwui.texture_cache_size=36
 ro.hwui.layer_cache_size=24
 persist.sysui.disableBlur=true
 ro.config.low_ram=true
 ro.lmk.kill_heaviest_task=true
 # end of file
+ro.config.force_multi_window=true
+dalvik.vm.heapstartsize=16m
+dalvik.vm.heapminfree=4m
+dalvik.vm.heapmaxfree=16m
+dalvik.vm.heaptargetutilization=0.6
+pm.dexopt.first-boot=speed-profile
+pm.dexopt.boot-after-ota=speed-profile
```

### 1.2 Differing kernel modules (103)
| module | build md5 | live md5 |
|---|---|---|
| `lib/modules/apple-a7-wlan.ko` | `53015e66a441ff9d39a45cc4a84d5ad5` | `269189db7e7b3ebcb05f7e7ae4458066` |
| `lib/modules/apple-d2186-adc.ko` | `b65aa56c9b1afaf5b5870b7e73ee0e1c` | `837bb8bcaf27a47d9c05914026f39243` |
| `lib/modules/apple_d2186_battery.ko` | `51c56137a9575ab3056b347ca1171bf9` | `319f9a31d0dd498e74c6217162efec49` |
| `lib/modules/apple-d2333-adc.ko` | `0fff7477013d90ebeb8b0ff3bf09b8e9` | `3f6967c89cb87d5e701cb67c1bbe43d7` |
| `lib/modules/apple_d2365_charger.ko` | `8223d3c0623a7f0a61efea7baae12e00` | `b762feab2f63f6e30c1fd8d0e77f3f7b` |
| `lib/modules/apple-msr.ko` | `2d365259de73e1c6d647897acb030c84` | `66c4519644dcd13f104934c212480f0a` |
| `lib/modules/apple-oscar.ko` | `525ad03159ea72fe7660d8e677abd3ad` | `9346bbcde87eb28be8b42236354487f0` |
| `lib/modules/apple-sio-dma.ko` | `6c6c2e9cff3fcf21c59d9de4f9cf3de2` | `c319013de91d0dbe70897d7f24e4c683` |
| `lib/modules/apple-sio.ko` | `708104520046313cd1c73c13c7d7ca52` | `6fbdecf0b76a496d78cd4806992eaa13` |
| `lib/modules/apple-vxd.ko` | `92573b03f2db9878a7a94dcb413d93a0` | `75198745392f69f7b6618559706fa0da` |
| `lib/modules/apple_z2.ko` | `0fb07cb7fe02e3d9ca71dfdc6c6961b8` | `20509874cf940721a16e86f3706085ae` |
| `lib/modules/asix.ko` | `014dc417319914d8bf4a95bcb784fd86` | `43d9e13826bfb8ffdc5509bc39417b82` |
| `lib/modules/asp.ko` | `053a1134e9740fb0708cb4ee52bd7c8f` | `87c50fd397a0ecae945582e14bbb3e4a` |
| `lib/modules/ax88179_178a.ko` | `0f22007db833758b4ab66732c5643777` | `856fa62e24061c4c1fefd455834cc374` |
| `lib/modules/ax88796b.ko` | `93cc02105de214f2dc76261b4dd77370` | `c06d66f2e62a98c9683bdde635a4547b` |
| `lib/modules/bluetooth.ko` | `d008d531799e58e1450f0decd902a850` | `de1debcc9ccc62ff88d6125791752591` |
| `lib/modules/bnep.ko` | `2e491c0f79e6d33570d53d9a5d6b55d5` | `340f37d475fc264123a4e7a685d8eb79` |
| `lib/modules/bsg.ko` | `3a47959da9b819d6cba41817afda3ba1` | `57eb21f97e1fae186123f9e4c331c0f1` |
| `lib/modules/btbcm.ko` | `af498f0c4430fef732ce5429b0ad23ad` | `2bdf0e9f2d55d8e6513868e5be28bad5` |
| `lib/modules/cdc_eem.ko` | `2682e607deb242095740a55c139a2a49` | `0f1bace840c415771a9ffc28cf9cd564` |
| `lib/modules/cdc_ether.ko` | `4813f650cfbed07c1077cd8b8abad72b` | `f343d4e68d210666cdebc3a2aa37cead` |
| `lib/modules/cdc_ncm.ko` | `7b7a921087231c383622bd3c27642944` | `8f105f844a9209020b751496f7aff0fc` |
| `lib/modules/clk-apple-nco.ko` | `1d77a959088b9ce021382f1994704875` | `2a51de5dbe05bd52b823b782e70eb29e` |
| `lib/modules/drm_exec.ko` | `a1c4a396742233d3aed06ce96578585b` | `74a7e7ea7da73ec5b01ad31aa227d9e2` |
| `lib/modules/drm_gpuvm.ko` | `38aad5ae5bf4d1b4fa3158da829401ef` | `12410ce4e129df6eae028171cbad7528` |
| `lib/modules/drv260x.ko` | `ab800692579ea8d2666796870f14da0b` | `7a0466f85cac25fe6ada3738e5c87902` |
| `lib/modules/exfat.ko` | `3ccde2737489b9d77053cdb8ace2100c` | `d76102e98fb832be2ac0eb74cb9fd709` |
| `lib/modules/fixed_phy.ko` | `864ba46b67200f9dd684e772438d44a0` | `edc2522dbdd277c3e69f3144fcf3d4e1` |
| `lib/modules/fwnode_mdio.ko` | `f40b270a94fbced3111c991a9bf62e38` | `21c8c7b246c3c9518c750ff05e0f3bd8` |
| `lib/modules/g_multi.ko` | `bd0b5dd4f2e020a6d31c248e79da37ab` | `8c5b4e1de94c2857f45b4e9326a05e42` |
| `lib/modules/gpio-regulator.ko` | `d989c99f96e044c3cbb44252c4db7196` | `4e1ca937c4061ea9f82c3721ab06dfde` |
| `lib/modules/gpu-sched.ko` | `5ed8e61c537264ff9b4c3585c40ecc1d` | `8e4b1cc16e06ee36151049696d65dd06` |
| `lib/modules/hci_uart.ko` | `da9964cf9a0226dd4e6789e16723c39c` | `7210e758b16c00d20128ea05a9f0ef1d` |
| `lib/modules/hid-microsoft.ko` | `ea03cb436807039e4fe01f7d5240dce9` | `a28b0af3f58ce2fd0ad65678c6ac66be` |
| `lib/modules/hidp.ko` | `93e08d916aa62ce62ce1bdb60fe00dc1` | `dbd7b3b7a0442f09ad2ef7db14d5f268` |
| `lib/modules/i2c-dev.ko` | `9b6e092bbfbe6e6bf0d8ff9d540869f7` | `6e0c85c7ce8f8b1db024d1ede3311dae` |
| `lib/modules/iio_hwmon.ko` | `73b59eb5aad96db784150a18a56ae933` | `26583deba1d83e99d331c40b57d1489f` |
| `lib/modules/industrialio.ko` | `2c14bd159e2097b27392c46303b6da95` | `333e16356d39515d2fedc9990e913e45` |
| `lib/modules/industrialio-triggered-buffer.ko` | `b4331807dd6ce68e51f2ce5ce65fd7a4` | `0c4c0bec0c4200b0fed8320aada7d09a` |
| `lib/modules/kfifo_buf.ko` | `f4f58719223785a5cfe9167962b9a68b` | `18808afe620b30ed4c246ab4d3076d0c` |
| `lib/modules/libarc4.ko` | `4f6249d157ca222e029fdb74095fce0a` | `47644c0d6321ee38d809a5fc3f83ab1f` |
| `lib/modules/libphy.ko` | `cb329ed7b102c1da2189ecb73a7286d4` | `f3cae4fa181aabe7ad18adfce9ba74eb` |
| `lib/modules/mac80211.ko` | `3a0892c81a61dd29e1e9422e40cc0d6d` | `5c2c2ce3aa67d26d1770c5d785bbc46d` |
| `lib/modules/mc.ko` | `0c753a250021c4a89086c0ebff6b76d9` | `30e8ebb094a0faeaaa94d3e26229cc72` |
| `lib/modules/mdio_bus.ko` | `c80bf87395e7e1a8ea7af967a2754e69` | `e55ca8c3e8826a9bbaef40ad1643b91b` |
| `lib/modules/mdio_devres.ko` | `e782b34c8bd4aa61c122667bf7d22680` | `b04429d20004af5372ec9bb2c4a5b6be` |
| `lib/modules/mii.ko` | `9b6db6876f18d73995a4ff5dc42af763` | `25f5b02af8e617bfb8a6c4b001dac74b` |
| `lib/modules/netconsole.ko` | `9b29e71e5ee72b24bfc5c5b9e9f917cb` | `2afab38f83d65554d269e9657b0d5420` |
| `lib/modules/nls_utf8.ko` | `5eebbc119fe27acfaae896f22903a29a` | `1bb599b495977a5d88599ab92074deea` |
| `lib/modules/nvme-core.ko` | `937d70ff45d1d7285e3dbc9d4427b297` | `63a4cca3746fa1106242e09bc3c79010` |
| `lib/modules/nvme.ko` | `91a132c72319da7f956d4277295603b2` | `b5cdce4c2661a3556187c329fa377f5e` |
| `lib/modules/of_mdio.ko` | `e3884e47e05e9a19c99e5574d17f8d39` | `0d548aaca8724df0787cd88f6ac99635` |
| `lib/modules/phylink.ko` | `c7b08afe0967516a067abac666ec1889` | `5a31abc6c3e786d87e1316a0fa3b8078` |
| `lib/modules/pmp_t8015_v1.ko` | `4ba2a71ce7faf9e2f52cc1892371ea8d` | `9627d35f1497f4d0227b0f14579d5635` |
| `lib/modules/powervr.ko` | `55892978ab878aee985ef16a1ba7d1bc` | `83c9755b5b070570d331eb55f8840073` |
| `lib/modules/r8152.ko` | `10f4f293f23673ca2ad9dea1aa3f1d2b` | `43984ac49f91d1b67d1ebc5d37ab43b3` |
| `lib/modules/r8153_ecm.ko` | `fd5f88df0c1208a694a7bf037422be66` | `651b1673e872d57f231017b14409bf8d` |
| `lib/modules/regmap-spi.ko` | `c95f5074fe3b5c1634d0a0417399d9e6` | `f2b3f0550cae43a3c5e64958a8f3c790` |
| `lib/modules/rfcomm.ko` | `44816f7c40db0bb31cf2ac265fb85f0d` | `eaf8f7b77011caef66aed2761cb5fde8` |
| `lib/modules/rndis_host.ko` | `0d5553be0c948baff1d261cb8d164432` | `d30e3f0b7eff81b6a084386d5d5a2fd2` |
| `lib/modules/scsi_common.ko` | `55e5b0cc8109e02cc075441a403e2bb4` | `399c70dea5aef3cb69b4f0d628cb81e3` |
| `lib/modules/scsi_mod.ko` | `6b7b89d30ffaa4bc2162dc4948e5350f` | `b9e0d455d1a7613eddaf2e464f1396ed` |
| `lib/modules/sd_mod.ko` | `26aecb8b644a625d26243d71c8aecada` | `c9e96b2da8e48db880888eb09c44f239` |
| `lib/modules/selftests.ko` | `16e421b46e3b48bc0d053ddd5e7a994d` | `44aa7d3f7f315a078891e749e5e8c25a` |
| `lib/modules/snd-hwdep.ko` | `f2ed7f0b54905a3f6335cfc42416be76` | `b58e63de17d5d89f26d44d77658c0b88` |
| `lib/modules/snd-pcm-dmaengine.ko` | `cc4c9cb95ca3d7f36fec5151711ac44e` | `61c31ae091ad2f0eb065d998ae1bd8d9` |
| `lib/modules/snd-soc-apple-s8000-mca.ko` | `0cccd1dbdbcbcd39b69e3148cbc7796e` | `cb23f5a89ad00f0d25b19025d6feb4b5` |
| `lib/modules/snd-soc-audio-graph-card2.ko` | `b54ec9658ad3cb7d4556378b54a8fb35` | `5fe60844c35f38ffbe1357d5f08fcd7a` |
| `lib/modules/snd-soc-core.ko` | `5e69c629ee40f2899684577021e83499` | `74678baf736e8979980c70eb59d71033` |
| `lib/modules/snd-soc-cs35l19.ko` | `4bd36b0ec6fc386d71930119eac6bd40` | `55af2593d206daf7bc33a6c57bc1ff5b` |
| `lib/modules/snd-soc-cs42l67.ko` | `c70ac02d405d1aeae923e0288ad03a27` | `f52c52ce6775fa4f24d6bb72723c1d92` |
| `lib/modules/snd-soc-cs42l81.ko` | `c786fdd05c3890e9062842a661b436a3` | `66178f766107c79a465e2b0ede077bc0` |
| `lib/modules/snd-soc-max98357a.ko` | `38a40f5cd515e6133a068c6976057821` | `a0966948d18164afbc1aafd36cc9dae7` |
| `lib/modules/snd-soc-max98721.ko` | `ec533f35c16e3967af5dbc0059c4c6c8` | `ab479b9e34075e0f2854a4e384185e02` |
| `lib/modules/snd-soc-simple-amplifier.ko` | `f7ec1467cc9b28ef667e3cc94763acee` | `24757acd746e4be6a6d1a1a39963f8a3` |
| `lib/modules/snd-soc-simple-card.ko` | `dcde18f3058306f5ff31bc49ad35922f` | `515e611d0d8dbd82004cac96f3416a3d` |
| `lib/modules/snd-soc-simple-card-utils.ko` | `8145708ced121ba04a2b44f3f5744355` | `a9b6b6ba02ad30e9bf9086753dc54cd5` |
| `lib/modules/snd-usb-audio.ko` | `3bb9b95af16f985a04ac025f29b2024a` | `825fa4e557f849a9508e9a89200c30f2` |
| `lib/modules/snd-usbmidi-lib.ko` | `21cfe3e6fb3290d6e005da27010e6ee9` | `a2bd6c3449a20443d1ea702c787c0ad7` |
| `lib/modules/spidev.ko` | `73a171001019fab102085f8098d5cc50` | `df45cc6edc1fa52b715832dd5ea677f6` |
| `lib/modules/t8010_isp.ko` | `3c688255fd4ff62a6955e3987b63b825` | `82e292c488420e3462c01d979018e910` |
| `lib/modules/tcp_bic.ko` | `b97f1cd331c18f4e4815cd7aeec43c8c` | `a8fcf1d4478aaf2bb006b9bdffa5e64a` |
| `lib/modules/tcp_htcp.ko` | `e7d4cddd34435aec2560224631ab1189` | `633494a6fdca9ffbe6b51798026935c6` |
| `lib/modules/tcp_westwood.ko` | `d200a2ad255e75ccd314768d95eeb813` | `dbb12783f14df7556d755f2cec5078d6` |
| `lib/modules/tsl2583.ko` | `9da9db2054ab4009334b64aa975d3223` | `8fe379c96277fd89b9d1c1ce3df2e82d` |
| `lib/modules/uas.ko` | `950966170fca7252c75bf9ca0bb4e9aa` | `172354aa307fa61297eedd4a52018195` |
| `lib/modules/usb_f_uvc.ko` | `60352a462f9d3410eb6ffa1bc9c2240a` | `777d634bc5042398f06889041df2829d` |
| `lib/modules/usbnet.ko` | `3c17fbe5c1fa9f53a43a80590b0e53a9` | `7e13ad6861cc5b98f3ef776a3439a08f` |
| `lib/modules/usb-storage.ko` | `7202ddb472891c1ac7288ce3bda352be` | `be0323bc867b157daaf36dd952657340` |
| `lib/modules/uvc.ko` | `2238ca05190049e1b7d923a193713509` | `412a183c2bc470834b697405c512b86d` |
| `lib/modules/v4l2-async.ko` | `141ea47104face65a81c45d931cc2221` | `8a78c3d05f70b53864152681bbbc58b5` |
| `lib/modules/v4l2-dv-timings.ko` | `c0b780660eabda077a3e8830b43a0d69` | `ab407c6f4eb2e395b28501bb95ece2b8` |
| `lib/modules/v4l2-fwnode.ko` | `50a30d47d0c9fa6eef00d1dd842b791d` | `b9e50806388952fa096aa1a9e8e92147` |
| `lib/modules/v4l2-h264.ko` | `846bb6ba2436965d2fda28c13df28f69` | `8631182e812298e9137fa5c403308e7f` |
| `lib/modules/v4l2-mem2mem.ko` | `c25f3bcde084dc5c1901aba938b13f96` | `3e413498652af84470d3a0d7ed2350cb` |
| `lib/modules/videobuf2-common.ko` | `b727d0d06cadb68127c962dce38ad9f8` | `10e52ed1db16f791384214099cd0bd1d` |
| `lib/modules/videobuf2-dma-contig.ko` | `fa989f664da008e95162efbd267162f5` | `2a88f4404d491cbc5eca4023f2a29555` |
| `lib/modules/videobuf2-dma-sg.ko` | `7d9614ea5ad913657a097f1c5c80607d` | `024b101edf7583558b01625835a13644` |
| `lib/modules/videobuf2-memops.ko` | `97e1ca61c5d94030356b2731e264f858` | `99080a91d07f231fcdec02180aa926bb` |
| `lib/modules/videobuf2-v4l2.ko` | `8ac580e7dc827a54b160863bdb2ea752` | `588c48a2c58b58c7f3c043adc81aff4e` |
| `lib/modules/videobuf2-vmalloc.ko` | `71a85ec7f2127ffed20fbee108f02ef6` | `e45c4c0c7a10600f87eb0a673ae8d9c8` |
| `lib/modules/videodev.ko` | `010aeb18001436ecb71cbc400befa20e` | `42a7bb55b8046edbfc5706ce12a45bc7` |
| `lib/modules/virt-dma.ko` | `18add830a7f781e68b8c521bd857ca30` | `f57c563fc585b2086782693be854e5a2` |

### 1.3 Live-only files (25)
| path | md5 | size/owner/perm (live) |
|---|---|---|
| `bin/hw/android.hardware.graphics.composer3-service.drmfb` | `7bb6af16e637183518b19723f974655d` |  |
| `build.prop.bak` | `dc0dd13d6b00194dfb7cbf594715e26f` |  |
| `etc/init/android.hardware.graphics.composer3-service.drmfb.rc` | `00271640e4b99024a85e4916f32738c0` |  |
| `etc/media_codecs_c2.xml` | `2cf6a60e1669dee0d05c4d9a747c8e2f` |  |
| `firmware/apple/j96-oscar.bin` | `1587dd7fa3dfc2f3ccb1814e81d38c6b` |  |
| `firmware/apple/vxd-fsa.bin` | `51028eabab0b927af62bca43d6287fa1` |  |
| `firmware/brcm/BCM.apple,j97-MUR.hcd` | `55852f2f346682f13b4505118050b67f` |  |
| `firmware/brcm/BCM.apple,j97-USI.hcd` | `49cb38f3370a0daf39d888ee64f93817` |  |
| `firmware/brcm/brcmfmac4350c2-pcie.apple,zinfandelb.bin` | `8e8f4354dec089f30fcdcbef8b6c495f` |  |
| `firmware/brcm/brcmfmac4350c2-pcie.apple,zinfandelb.clm_blob` | `204d7f35f35234d1c3aaf8fa32bf00a0` |  |
| `firmware/brcm/brcmfmac4350c2-pcie.apple,zinfandelb-STEL-m-4.13.txt` | `d1d61e53cb06f41c9a52a2f04a9bbc87` |  |
| `firmware/brcm/brcmfmac4350c2-pcie.apple,zinfandelb-STEL-m-4.15.txt` | `d1d61e53cb06f41c9a52a2f04a9bbc87` |  |
| `firmware/brcm/brcmfmac4350c2-pcie.apple,zinfandelb-STEL-m-4.9.txt` | `d1d61e53cb06f41c9a52a2f04a9bbc87` |  |
| `firmware/brcm/brcmfmac4350c2-pcie.apple,zinfandelb-STEL-u-3.11.txt` | `a85335b714ea00ed6db35e80fbb568ae` |  |
| `firmware/brcm/brcmfmac4350c2-pcie.apple,zinfandelb-STEL-u-3.1.txt` | `a85335b714ea00ed6db35e80fbb568ae` |  |
| `firmware/brcm/brcmfmac4350c2-pcie.apple,zinfandelb-STEL-u-3.9.txt` | `a85335b714ea00ed6db35e80fbb568ae` |  |
| `firmware/brcm/brcmfmac4350c2-pcie.apple,zinfandelb.txcap_blob` | `9435e14f81d310ee3269d6fd97111733` |  |
| `firmware/brcm/brcmfmac4350-pcie.apple,zinfandelb.bin` | `b496bd903fa3fa407257a9bb89988bef` |  |
| `firmware/brcm/brcmfmac4350-pcie.apple,zinfandelb.clm_blob` | `77d83e18cc6020eac08bbec1e2a936aa` |  |
| `firmware/brcm/brcmfmac4350-pcie.apple,zinfandelb-STEL-m-4.15.txt` | `d1d61e53cb06f41c9a52a2f04a9bbc87` |  |
| `firmware/brcm/brcmfmac4350-pcie.apple,zinfandelb-STEL-u-3.11.txt` | `a85335b714ea00ed6db35e80fbb568ae` |  |
| `firmware/brcm/brcmfmac4350-pcie.apple,zinfandelb.txcap_blob` | `a79983fff22ed3a63746c48ba7cab5e5` |  |
| `lib64/android.hardware.drm.common-V1-ndk.so` | `3ca639c49fafdc12d0e2cf508cd19d31` |  |
| `lib64/android.hardware.graphics.composer3-V5-ndk.so` | `e036d64857a59495ed4e111e5c69b036` |  |
| `lib/modules/modules.load` | `d41d8cd98f00b204e9800998ecf8427e` |  |

Notes on live-only files:
- `bin/hw/android.hardware.graphics.composer3-service.drmfb` (`7bb6af16…`, 2026-12-17 13:50) and `etc/init/android.hardware.graphics.composer3-service.drmfb.rc` (`00271640…`): composer v9 (NEON YUV + BGRA client target) deployed live.
- `etc/media_codecs_c2.xml` (`2cf6a60e…`): v4l2_codec2 Codec2 config exposing H.264 decoder.
- `lib64/android.hardware.drm.common-V1-ndk.so` (`3ca639c4…`) and `lib64/android.hardware.graphics.composer3-V5-ndk.so` (`e036d648…`): newer NDK shim libs for composer/drm.
- `firmware/apple/j96-oscar.bin` (`1587dd7f…`), `firmware/apple/vxd-fsa.bin` (`51028eab…`) and the 14 `firmware/brcm/*zinfandelb*` / `BCM.apple,j97-*.hcd` files (md5s in table): firmware prebuilts copied to `/vendor` outside the image.
- `build.prop.bak` (`dc0dd13d…`): backup of image `build.prop` before live prop edits.
- `lib/modules/modules.load` (empty, 0 bytes): live placeholder/cleared load list; boot module loading relies on `modules.dep`/ueventd.

## 2. `/system` summary
- Live `/system`: 6180 files; image `/system`: 6180 files under `system/` (image additionally carries top-level `init.environ.rc`, which live `/system` scan does not include; `/init.environ.rc` exists on device root).
- 3 files differ in content; 0 files exist only live or only in the image.

| path | build md5 | live md5 |
|---|---|---|
| `bin/surfaceflinger` | `fd9929387c8490348df8a0bfb5590895` | `30cfff272b8a356e39df7d0e18f888e7` |
| `system_ext/priv-app/Launcher3QuickStep/oat/arm64/Launcher3QuickStep.odex` | `13281034832041d6780f299637b0df3e` | `88172c2ab5ab1e2ebd45cdf549b93a68` |
| `system_ext/priv-app/Launcher3QuickStep/oat/arm64/Launcher3QuickStep.vdex` | `787fc7b497e20f0b356cd4d935847ab1` | `9605906f611e0506474694709245af00` |

Details:
- `bin/surfaceflinger`: live `30cfff27…` (`2026-12-16 22:56`, YV12 guard build) vs image `fd992938…`.
- `system_ext/priv-app/Launcher3QuickStep/oat/arm64/Launcher3QuickStep.odex` / `.vdex`: recompiled AOT (live `88172c2a…`/`9605906f…`, 2026-12-17 00:38; `pm dexopt`/speed-profile run) vs image `13281034…`/`787fc7b4…`.
- All other matched system files (ANGLE libs `b08f8db8…`, `bc070964…`, `3120b595…`, `NOTICE.xml.gz` `bfc6f9b7…`, `linker.config.pb` `a3ebb605…`, `libhwui.so` `08099cb8…`, `libgui.so` `979ddf99…`, all four `build.prop` files) match the build image.

## 3. Runtime/non-partition changes (not files in `vendor.img`/`system.img`)
- Both `/vendor` and `/system` are mounted rw on the tablet; live writes persist on the ext4 partitions across reboots until images are flashed.
- Live property `ro.vendor.v4l2_codec2.decoder.supported.h264=1` was set with `setprop` on 2026-12-17, not persisted in `/vendor/build.prop`; it disappeared after the 2026-12-18 15:53 reboot.
- After the 2026-12-18 reboot, `apple_vxd`/`videobuf2_dma_sg` failed to load at boot (`apple_vxd: Unknown symbol vb2_dma_sg_memops (-2)`; old `modules.dep` `2c4f2bef…` does not encode the vxd→dma-sg dependency), so `c2.v4l2.avc.decoder` is not exposed despite updated files on `/vendor`.
- Live sysfs tuning previously applied (e.g. cpufreq/GPU parameters) and `/data/local/tmp` helpers/scripts/backups are outside the build images; see `notes.md` sections 8–10 and `/data/local/tmp` listing (including `touchboost`, `backup-vxd-20261218/`, `fixes-v5..v7/`, `composer-v9-drmfb`, old module tarballs, test images/wav/dumps).

## 4. Post-repartition installed images (2026-12-18 16:45, current device state)

- `asp0n1` was repartitioned to a new 4096-B GPT (no APFS/old Android):
  p1 `system` 2,147,459,072 B, p2 `vendor` 268,435,456 B, p3 `metadata`
  16,777,216 B ext4, p4 `userdata` 10,882,928,640 B ext4 (`-m 0`, UUID
  `9a08e37a-9a8d-4d28-86e4-41cb19abe7ac`), p5 `swap` 2,684,354,560 B
  (2.5 GiB, swap UUID `004cbf91-d657-4bfa-89b4-1e5d67ba25de`). Full table,
  LBAs and GPT hashes are in `notes.md` §13.1.
- `out/install-20261218/system-installed.img` (sha256 `ba08e4f6…`) = baseline
  `out/system.img` + the 3 live files from §2 (`surfaceflinger`
  `30cfff27…`, Launcher odex `88172c2a…`, vdex `9605906f…`), resized to fill
  p1 and flashed to p1.
- `out/install-20261218/vendor-installed.img` (sha256 `4ca4a786…`) = baseline
  `out/vendor.img` + live `/vendor` tree from §1 (covering the 108 differing
  common files and 25 live-only files) + updated 2026-12-18 kernel modules
  (`apple_z2.ko` `59cfd78e…`, `apple-vxd.ko` `853ae13b…`,
  `videobuf2-dma-sg.ko` `f88b71ed…`, `modules.dep` `a9775eb5…` with vxd →
  dma-sg ordering; `modules.blocklist` preserved) + persistent `/vendor/build.prop`
  props (`ro.vendor.v4l2_codec2.decoder.supported.h264=1`,
  `ro.vendor.v4l2_codec2.decode_concurrent_instances=4`,
  `debug.stagefright.c2-poolmask=0xf50000`, file md5 `3f4126a9…`) +
  `/etc/fstab.zram` with zram 25% (`swapprio=100`) and p5 disk swap 2.5 GiB
  (`swapprio=10`, file md5 `2cfcde46bd2238221d941ae2b95bacea`). Flashed to p2;
  all key files and 16 Wi-Fi `brcm` firmware files verified on device ro.
- Current tablet is still in Lineage recovery; new Android has not yet been
  booted, so old live-only runtime differences (sysfs tuning, `/data/local/tmp`
  helpers) are gone with the old userdata and only the min iOS backup remains
  in `artifacts/ipad-j97-ios-partitions-20261218/`. Latest payload is
  `out/m1n1-boot-touch-watchdog-20261218.bin` (md5 `d0213611…`).

## 5. Live changes after the 2026-12-18 ibss boot

- `/vendor/firmware/apple/j96-fwstart.z2fw` — **live-only**, pushed with
  `adb remount` + `adb push`; 58900 B, md5 `d9e176f893be55754280f1c9f382c365`,
  mode `0644 root:root`, context `u:object_r:vendor_firmware_file:s0`. It is not
  present in `out/install-20261218/vendor-installed.img`. Source of truth is
  `device-apple-j97/prebuilts/firmware/apple/j96-fwstart.z2fw` (same md5); add
  that prebuilt to the vendor image on the next build/install so touch works
  after a fresh flash. Without it `apple_z2` failed to boot with `error -2`.
- `com.android.systemui` package state — **live-only in `/data`**, disabled with
  `pm disable-user` then `pm disable` (`enabled=2`). It survives a tethered boot
  but is lost on factory reset or `userdata.img` flash. Not represented in any
  system/vendor image; re-apply manually if needed.
- `Settings.Secure/navigation_mode` is still `2` (gestures) on disk and live;
  attempts to force `0` did not persist. RRO `…navbar.gestural` remains enabled.
- `/vendor/etc/media_codecs_c2.xml` — **live-only difference** (2026-12-21):
  `c2.v4l2.avc.decoder` rank lowered `512` -> `1` via `adb remount` + `sed`
  (750 B, md5 `a0a9bd895cdf8c8e04c6f02c93c90673`; old md5 `2cf6a60e...`).
  Backup on device `/data/local/tmp/media_codecs_c2.xml.bak-20261221`, local
  snapshot `.snapshots/2026-12-21-pre-hw-rank/media_codecs_c2.xml`. It is
  **not** in `out/install-20261218/vendor-installed.img` (still rank 512). The
  local source-of-truth `device-apple-j97/configs/media/media_codecs_c2.xml`
  has the same change (md5 matches); sync to VM staging/active tree is pending
  until the terminated VM is started.
- `persist.log.tag` — **live runtime property change** (2026-12-21): was
  `Settings` (suppressed nearly all logcat output), set with
  `adb shell setprop persist.log.tag V` to restore Android logging during video
  playback diagnosis. Verified `getprop persist.log.tag` = `V`. Stored in
  `/data/property/persistent_properties`; survives reboot, lost on data
  wipe/factory reset, not present in `vendor.img`/`system.img`. Restore with
  `setprop persist.log.tag Settings` (verbose logging creates logd compression
  noise in `dmesg`). See `notes.md` §16.5.
- Graphics dma-buf leak (not a partition change): at 15:59 the live allocator
  service (`android.hardware.graphics.allocator-service.minigbm_upstream`) held
  1,145 dma-buf fds and the composer service held 176; `dma_buf/bufinfo` showed
  1,123 objects / ~5.98 GB logical, causing severe memory pressure and V4L2
  decoder buffer-allocation stalls (see `notes.md` §16.5).
- `/vendor/lib64/libgallium_dri.so` — **live-only difference** (2026-12-22):
  patched with `patches/orchard-mesa-android/zink-scanout-close-ro-fd.patch` to
  close `ro_scanout_fd` in `zink` `resource_create()` (`md5
  84fd37731cee113b70aeefcb4c3aee26`, 18,015,976 B, `u:object_r:same_process_hal_file:s0`).
  Backup of the previous `/vendor/lib64/libgallium_dri.so` is in
  `.snapshots/2026-12-22-pre-fdtrace/libgallium_dri.so`. Survives reboot, lost on
  `vendor.img` flash until rebuilt with the patch. Eliminated the 2.95 GB
  dma-buf FD leak in `android.hardware.graphics.allocator-service.minigbm_upstream`
  (`dmabuf=0` after 3× `screencap`, `MemAvailable` `395 -> 1,145 MB`).
- `/vendor/etc/init/hw/init.j97.rc` — **live-only difference** (2026-12-23):
  updated with `cpuset` (`background`/`system-background`/`restricted` → `1` on
  `early-boot` and `sys.boot_completed=1`), `a8_perf_min=2`, `a8_perf_max=3`,
  `scaling_min_freq=600000`, `vm.page-cluster=0`, `on init` `setprop` for
  `dalvik.vm.heap{startsize=16m,minfree=4m,maxfree=16m,targetutilization=0.6}`,
  `debug.egl.blobcache.multifile{=true,_limit=134217728,_entry_limit=1048576}`,
  and `vendor.hwc.drmfb.device_composition=0` (GPU `RE Vulkan` + `BGRA_8888`
  zero-copy scanout on `apple_adbe_drm`; `md5 723569dab747bd234125863ba1cd3767`,
  2,509 B, `u:object_r:vendor_configs_file:s0`; backups in
  `.snapshots/2026-12-23-pre-client-comp-init/init.j97.rc`,
  `.snapshots/2026-12-22-pre-init-rc/init.j97.rc`, and
  `.snapshots/2026-12-22-pre-heap-cache/init.j97.rc`). Survives reboot, lost on
  `vendor.img` flash. Reflected in `device-apple-j97/configs/init/init.j97.rc`
  and `device-apple-j97/device.mk`, and synced to VM.
- `/vendor/lib64/libv4l2_codec2_{components,v4l2,common}.so` & `/vendor/bin/hw/android.hardware.media.c2-service-v4l2` — **live-only difference** (2026-12-22):
  rebuilt from `external/v4l2_codec2` with `patches/v4l2-codec2-stateless-h264.patch`
  (`kNumInputBuffers=8`, `kInputBufferSizeFor1080p=2MB`; backups in
  `.snapshots/2026-12-22-pre-v4l2-fix/`). `md5`: `libv4l2_codec2_components.so`
  `5167e8c655edc6d5d01ee4974894823c`, `libv4l2_codec2_v4l2.so`
  `18b6696d542d42a1f99e8664eb7011ac` (updated 2026-12-23 for SPS `OUTPUT_MPLANE`
  sizing + `frame_cropping_flag`, previous `cb043d9ada3d1f8b9d032fda8d14e6c3`
  backed up in `.snapshots/2026-12-23-pre-v4l2-sps-crop/`), `libv4l2_codec2_common.so`
  `a361c00d0ead43ee3d7f0086f0e11384`, `android.hardware.media.c2-service-v4l2`
  `5e4dd9ee88ef3f09ff303f84a06b2cfc`. Survives reboot, lost on `vendor.img` flash
  until next full ROM build. Fixed `c2.v4l2.avc.decoder` 18.8 s `REQBUFS`
  timeout (`140 ms` after fix).
- `/vendor/bin/hw/android.hardware.graphics.composer3-service.drmfb` — **live-only difference** (2026-12-23):
  rebuilt from `hardware/mainline/common` with `patches/drmfb-composer-device-neon-yuv.patch` +
  `patches/drmfb-composer-scan-alpha-opt.patch` + `patches/drmfb-composer-blit-opt.patch` +
  `patches/drmfb-composer-hw-overlay-zerocopy.patch` (`238,192 B`,
  `md5 975b77efc64a7ab3589e4cc9d552b8e6`; live deployed 2026-12-23; backups:
  v2 `md5 8709fea63246a0db9b317b9c505bd1f0` in `.snapshots/2026-12-23-pre-drmfb-overlay/`,
  v1 `md5 56c50e9c8a5da437f5de799293f7841c` in `.snapshots/2026-12-23-pre-kernel-adbe-ov/`,
  original `md5 7bb6af16e637183518b19723f974655d` in `.snapshots/2026-12-23-pre-drmfb-opt/`).
  Survives reboot, lost on `vendor.img` flash until next ROM build; patches hooked
  in `scripts/sync_and_prep.sh` and synced to VM `/mnt/build/patches-j97/`.
- `/vendor/lib64/libminigbm_gralloc_upstream.so` — **live-only difference** (2026-12-23):
  rebuilt from `external/minigbm-upstream` with `patches/minigbm-upstream-gbm-mesa-bo-release.patch`
  (`.bo_release = gbm_mesa_bo_destroy` in `gbm_mesa_driver/gbm_mesa_driver.cpp`;
  `135,944 B`, `md5 11147dc8e9e47be849bcc3fae104e4b4`; backup of previous
  `md5 049b4d18b44cf695aaf3776357bf5125` in `.snapshots/2026-12-23-pre-minigbm-leakfix/`).
  Survives reboot, lost on `vendor.img` flash until next ROM build; patch hooked
  in `scripts/sync_and_prep.sh` and synced to VM `/mnt/build/patches-j97/`.
  Eliminated the `GbmMesaBoPriv::fds` (`flags=02`) `dma-buf` FD leak (`951 -> 172 MiB`,
  `0` leaked `NotificationShade`/`settings` FDs).
- LineageOS setting `key_home_double_tap_action=2` (`Action.APP_SWITCH` = Recents) —
  applied via `settings put --lineage system key_home_double_tap_action 2` (2026-12-23;
  previously `null`). Survives reboot in `/data/system/users/0/`.
- `/vendor/lib/modules/*.ko` (103 modules) — **live-only difference** (2026-12-23):
  all 103 modules replaced via recovery (`asp0n1p2`) with the matching `7.3.0-rc1+`
  set built alongside `out/kernel-adbe-ov/kernel` (`j97-adbe-t7000-overlay-xbgr.patch` +
  `j97-vxd-dev-buf-sg.patch`, `apple-vxd.ko` `md5 57a54b4cef29ec51ec03d13aad0b13e1`;
  backup `vendor-mods-bak.tar.gz` in `.snapshots/2026-12-23-pre-kernel-adbe-ov/`).
  Requires booting with `KERNEL_OVERRIDE="$PWD/out/kernel-adbe-ov/kernel" DTB_OVERRIDE="$PWD/out/kernel-adbe-ov/dtb-j97-adbe.img" bash scripts/boot_system.sh`.
